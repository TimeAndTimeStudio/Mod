package studio.timeandtime.claimmap.world;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * PregenManager: Manages controlled chunk generation across worlds.
 * Runs strictly in Square (สี่เหลี่ยมตามรัศมีบล็อก) and Auto-Detects existing chunks on disk (Option B)
 * so existing chunks from prior 1k runs or player exploration are automatically skipped.
 */
public class PregenManager {
	private static final Logger LOGGER = LoggerFactory.getLogger("timesmp-pregen");
	private static final PregenManager INSTANCE = new PregenManager();

	public static PregenManager instance() {
		return INSTANCE;
	}

	public enum TaskStatus {
		RUNNING,
		PAUSED,
		COMPLETED,
		CANCELLED
	}

	public static class PregenTask {
		public final String worldName;
		public final int centerX;
		public final int centerZ;
		public final int radiusChunks;
		public final int totalChunks;
		public final int skippedExisting;

		public int currentChunkIndex = 0;
		public TaskStatus status = TaskStatus.RUNNING;
		public long startTime = System.currentTimeMillis();
		public long lastSaveTime = System.currentTimeMillis();

		// Transient list of chunks to generate
		public transient List<ChunkPos> chunkList = new ArrayList<>();
		public transient Set<ChunkPos> inFlight = ConcurrentHashMap.newKeySet();
		public transient AtomicInteger completedCount = new AtomicInteger(0);

		public PregenTask(String worldName, int centerX, int centerZ, int radiusChunks, File dimensionDir) {
			this.worldName = worldName;
			this.centerX = centerX;
			this.centerZ = centerZ;
			this.radiusChunks = radiusChunks;

			int skipped = 0;
			// Build square coordinates only
			for (int dx = -radiusChunks; dx <= radiusChunks; dx++) {
				for (int dz = -radiusChunks; dz <= radiusChunks; dz++) {
					int cx = centerX + dx;
					int cz = centerZ + dz;

					// Option B: Auto-detect if chunk already exists on disk (.mca)
					if (dimensionDir != null && RegionChunkChecker.doesChunkExist(dimensionDir, cx, cz)) {
						skipped++;
						continue; // Skip chunk already generated!
					}
					chunkList.add(new ChunkPos(cx, cz));
				}
			}

			this.skippedExisting = skipped;

			// Sort spiral out from center
			chunkList.sort(Comparator.comparingInt(c -> {
				int dx = c.x() - centerX;
				int dz = c.z() - centerZ;
				return Math.max(Math.abs(dx), Math.abs(dz)); // Square rings
			}));
			this.totalChunks = chunkList.size();
		}
	}

	private final Map<String, PregenTask> activeTasks = new ConcurrentHashMap<>();
	private final int maxInFlight = 24;
	private final double maxMspt = 38.0;
	private volatile long lastDiskCheckMs;
	private volatile long lastDiskFreeBytes = Long.MAX_VALUE;
	private static final long MIN_FREE_DISK_BYTES = 20L * 1024L * 1024L * 1024L;

	public String statusJson() {
		StringBuilder sb = new StringBuilder("{\"tasks\":[");
		boolean first = true;
		for (PregenTask t : activeTasks.values()) {
			if (!first) sb.append(',');
			first = false;
			int done = t.completedCount.get();
			double pct = t.totalChunks > 0 ? (done * 100.0 / t.totalChunks) : 100.0;
			long elapsed = Math.max(1, (System.currentTimeMillis() - t.startTime) / 1000);
			double cps = (double) done / elapsed;
			sb.append(String.format(java.util.Locale.ROOT,
					"{\"world\":\"%s\",\"status\":\"%s\",\"radiusBlocks\":%d,\"done\":%d,\"total\":%d,\"skipped\":%d,\"percent\":%.1f,\"cps\":%.2f}",
					t.worldName, t.status, t.radiusChunks * 16, done, t.totalChunks, t.skippedExisting, pct, cps));
		}
		sb.append("]}");
		return sb.toString();
	}

	public synchronized boolean startTask(String worldName, int centerX, int centerZ, int radiusBlocks, CommandSourceStack source) {
		int radiusChunks = Math.max(1, radiusBlocks / 16);
		if (activeTasks.containsKey(worldName) && activeTasks.get(worldName).status == TaskStatus.RUNNING) {
			if (source != null) {
				source.sendFailure(Component.literal("§cมีงาน Pregen โลก " + worldName + " กำลังทำงานอยู่แล้ว"));
			}
			return false;
		}

		MinecraftServer server = source != null ? source.getServer() : null;
		File dimDir = null;
		if (server != null) {
			ServerLevel lvl = findLevel(server, worldName);
			if (lvl != null) {
				dimDir = getDimensionDirectory(server, lvl);
			}
		}

		PregenTask task = new PregenTask(worldName, centerX >> 4, centerZ >> 4, radiusChunks, dimDir);
		activeTasks.put(worldName, task);
		saveTaskState(task);

		String msg = String.format("§aเริ่ม Pregen โลก §e%s §a(สี่เหลี่ยม รัศมี %d บล็อก | ต้องทำใหม่: §e%d ชังก์ §a| ข้ามของเดิม: §b%d ชังก์§a)",
				worldName, radiusBlocks, task.totalChunks, task.skippedExisting);
		LOGGER.info(msg);
		if (source != null) {
			source.sendSuccess(() -> Component.literal(msg), true);
		}
		return true;
	}

	public synchronized boolean pauseTask(String worldName, CommandSourceStack source) {
		PregenTask task = activeTasks.get(worldName);
		if (task != null && task.status == TaskStatus.RUNNING) {
			task.status = TaskStatus.PAUSED;
			saveTaskState(task);
			if (source != null) source.sendSuccess(() -> Component.literal("§eหยุดชั่วคราว Pregen โลก " + worldName), true);
			return true;
		}
		if (source != null) source.sendFailure(Component.literal("§cไม่มีงาน Pregen ที่กำลังทำงานในโลก " + worldName));
		return false;
	}

	public synchronized boolean resumeTask(String worldName, CommandSourceStack source) {
		PregenTask task = activeTasks.get(worldName);
		if (task != null && task.status == TaskStatus.PAUSED) {
			task.status = TaskStatus.RUNNING;
			if (source != null) source.sendSuccess(() -> Component.literal("§aทำต่อ Pregen โลก " + worldName), true);
			return true;
		}
		if (source != null) source.sendFailure(Component.literal("§cไม่มีงาน Pregen ที่หยุดพักอยู่ในโลก " + worldName));
		return false;
	}

	public synchronized boolean cancelTask(String worldName, CommandSourceStack source) {
		PregenTask task = activeTasks.remove(worldName);
		if (task != null) {
			task.status = TaskStatus.CANCELLED;
			deleteTaskState(worldName);
			if (source != null) source.sendSuccess(() -> Component.literal("§cยกเลิกงาน Pregen โลก " + worldName + " เรียบร้อย"), true);
			return true;
		}
		if (source != null) source.sendFailure(Component.literal("§cไม่มีงาน Pregen ในโลก " + worldName));
		return false;
	}

	public void showStatus(String worldName, CommandSourceStack source) {
		if (worldName != null) {
			PregenTask task = activeTasks.get(worldName);
			if (task == null) {
				source.sendFailure(Component.literal("§cไม่มีงาน Pregen ในโลก " + worldName));
				return;
			}
			printTaskStatus(task, source);
		} else {
			if (activeTasks.isEmpty()) {
				source.sendSuccess(() -> Component.literal("§7ไม่มีงาน Pregen ที่กำลังดำเนินการ"), false);
				return;
			}
			for (PregenTask t : activeTasks.values()) {
				printTaskStatus(t, source);
			}
		}
	}

	private void printTaskStatus(PregenTask task, CommandSourceStack source) {
		int done = task.completedCount.get();
		int total = task.totalChunks;
		double pct = total > 0 ? (done * 100.0 / total) : 100.0;
		long elapsedSec = (System.currentTimeMillis() - task.startTime) / 1000;
		double cps = elapsedSec > 0 ? (double) done / elapsedSec : 0.0;
		long leftSec = cps > 0 ? (long) ((total - done) / cps) : 0;

		String text = String.format("§6[%s] §fสถานะ: §e%s §7| §fเสร็จ: §a%d/%d (%.1f%%) §7| §fข้ามเดิม: §b%d §7| §fความเร็ว: §b%.1f ch/s §7| §fเหลือ: §e%02d:%02d",
				task.worldName, task.status, done, total, pct, task.skippedExisting, cps, leftSec / 60, leftSec % 60);
		source.sendSuccess(() -> Component.literal(text), false);
	}

	/**
	 * Called every server tick from ServerTickEvents.END_SERVER_TICK.
	 */
	public void tick(MinecraftServer server) {
		if (activeTasks.isEmpty()) return;

		// Idle-aware adaptive throttling (admin-triggered only)
		int online = server.getPlayerList().getPlayerCount();
		if (online >= 4) return; // Pause dispatching when 4+ players are online
		int effectiveMaxInFlight = online == 0 ? maxInFlight : 4;
		double effectiveMaxMspt = online == 0 ? maxMspt : 26.0;

		// Heap guard (>78% used -> pause dispatching to prevent OOM)
		Runtime rt = Runtime.getRuntime();
		long maxMem = rt.maxMemory();
		if (maxMem > 0 && (double) (rt.totalMemory() - rt.freeMemory()) / maxMem > 0.78) {
			return;
		}

		// Disk guard (check every 30s; pause if < 20 GB free)
		long nowMs = System.currentTimeMillis();
		if (nowMs - lastDiskCheckMs > 30_000L) {
			lastDiskCheckMs = nowMs;
			lastDiskFreeBytes = server.getWorldPath(LevelResource.ROOT).toFile().getUsableSpace();
		}
		if (lastDiskFreeBytes < MIN_FREE_DISK_BYTES) {
			return;
		}

		// Check server load
		double currentMspt = server.getAverageTickTimeNanos() / 1_000_000.0;
		if (currentMspt > effectiveMaxMspt) {
			return;
		}

		for (Iterator<Map.Entry<String, PregenTask>> it = activeTasks.entrySet().iterator(); it.hasNext(); ) {
			Map.Entry<String, PregenTask> entry = it.next();
			PregenTask task = entry.getValue();

			if (task.status != TaskStatus.RUNNING) {
				if (task.status == TaskStatus.COMPLETED || task.status == TaskStatus.CANCELLED) {
					it.remove();
				}
				continue;
			}

			// Find ServerLevel for task
			ServerLevel level = findLevel(server, task.worldName);
			if (level == null) {
				continue;
			}

			// Pump tasks up to effectiveMaxInFlight
			while (task.inFlight.size() < effectiveMaxInFlight && task.currentChunkIndex < task.chunkList.size()) {
				ChunkPos pos = task.chunkList.get(task.currentChunkIndex++);
				task.inFlight.add(pos);

				// Request chunk future asynchronously at FULL status
				level.getChunkSource().getChunkFuture(pos.x(), pos.z(), ChunkStatus.FULL, true).thenAccept(result -> {
					task.inFlight.remove(pos);
					if (result.isSuccess()) {
						task.completedCount.incrementAndGet();
					}
				});
			}

			// Save state periodically
			if (System.currentTimeMillis() - task.lastSaveTime > 10_000) {
				task.lastSaveTime = System.currentTimeMillis();
				saveTaskState(task);
			}

			// Check completion
			if (task.currentChunkIndex >= task.chunkList.size() && task.inFlight.isEmpty()) {
				task.status = TaskStatus.COMPLETED;
				deleteTaskState(task.worldName);
				LOGGER.info("§aPregen โลก {} เสร็จสมบูรณ์! รวมสร้างใหม่ {} ชังก์ (ข้ามชังก์เดิม {})",
						task.worldName, task.totalChunks, task.skippedExisting);
				it.remove();
			}
		}
	}

	/** Resolves a pregen target name to the live level, or {@code null}. */
	public ServerLevel findLevel(MinecraftServer server, String worldName) {
		if (server == null || worldName == null || worldName.isBlank()) return null;
		String spec = worldName.trim();
		if ("main".equalsIgnoreCase(spec) || "overworld".equalsIgnoreCase(spec)) {
			return server.overworld();
		}
		// Full identifier (timesmp:find_nether) or bare dimension path (find_nether).
		String path = spec.contains(":") ? spec.substring(spec.indexOf(':') + 1) : spec;
		for (ServerLevel lvl : server.getAllLevels()) {
			String id = lvl.dimension().identifier().toString();
			if (id.equalsIgnoreCase(spec) || lvl.dimension().identifier().getPath().equalsIgnoreCase(path)) {
				return lvl;
			}
		}
		return null;
	}

	/**
	 * The on-disk chunk folder for a level, used to skip chunks that already
	 * exist. The main overworld, its {@code DIM-1}/{@code DIM1} and the shared
	 * dimensions live under the main world folder; a managed world keeps its
	 * overworld and its own Nether/End under {@code worlds/<name>}.
	 */
	public File getDimensionDirectory(MinecraftServer server, ServerLevel level) {
		net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> key = level.dimension();
		String namespace = key.identifier().getNamespace();
		String path = key.identifier().getPath();
		File mainRoot = server.getWorldPath(LevelResource.ROOT).toFile();
		if (level == server.overworld() || key.equals(net.minecraft.world.level.Level.OVERWORLD)) {
			File modern = new File(mainRoot, "dimensions/minecraft/overworld");
			return modern.isDirectory() ? modern : mainRoot;
		}
		if (key.equals(net.minecraft.world.level.Level.NETHER)) {
			File modern = new File(mainRoot, "dimensions/minecraft/the_nether");
			return modern.isDirectory() ? modern : new File(mainRoot, "DIM-1");
		}
		if (key.equals(net.minecraft.world.level.Level.END)) {
			File modern = new File(mainRoot, "dimensions/minecraft/the_end");
			return modern.isDirectory() ? modern : new File(mainRoot, "DIM1");
		}
		if (PortalRouting.NAMESPACE.equals(namespace)) {
			File worldFolder = managedWorldFolder(server, level, path);
			if (worldFolder != null) {
				if (path.endsWith(PortalRouting.NETHER_SUFFIX)) {
					File bundled = new File(worldFolder, "dimensions/minecraft/the_nether");
					return bundled.isDirectory() ? bundled
							: new File(worldFolder, "dimensions/timesmp/" + path);
				}
				if (path.endsWith(PortalRouting.END_SUFFIX)) {
					File bundled = new File(worldFolder, "dimensions/minecraft/the_end");
					return bundled.isDirectory() ? bundled
							: new File(worldFolder, "dimensions/timesmp/" + path);
				}
				File modernOverworld = new File(worldFolder, "dimensions/minecraft/overworld");
				return modernOverworld.isDirectory() ? modernOverworld : worldFolder;
			}
		}
		return new File(new File(mainRoot, "dimensions"), namespace + "/" + path);
	}

	/** The folder of the managed world that owns {@code level}, or a best guess. */
	private File managedWorldFolder(MinecraftServer server, ServerLevel level, String path) {
		String worldName = stripDimensionSuffix(path);
		try {
			studio.timeandtime.claimmap.world.WorldManager worldManager =
					studio.timeandtime.claimmap.ClaimMap.instance() == null ? null
							: studio.timeandtime.claimmap.ClaimMap.instance().worldManager();
			if (worldManager != null) {
				WorldDefinition def = worldManager.definitionOf(level);
				if (def != null) return def.folder().toFile();
				String configured = worldManager.directory();
				if (configured != null && !configured.isBlank()) {
					File dir = new File(configured);
					if (!dir.isAbsolute()) {
						dir = new File(server.getWorldPath(LevelResource.ROOT).toFile().getParentFile(), configured);
					}
					return new File(dir, worldName);
				}
			}
		} catch (Throwable ignored) {
			// Fall through to the default worlds/ folder below.
		}
		File mainRoot = server.getWorldPath(LevelResource.ROOT).toFile();
		return new File(new File(mainRoot.getParentFile(), "worlds"), worldName);
	}

	private static String stripDimensionSuffix(String path) {
		if (path.endsWith(PortalRouting.NETHER_SUFFIX)) {
			return path.substring(0, path.length() - PortalRouting.NETHER_SUFFIX.length());
		}
		if (path.endsWith(PortalRouting.END_SUFFIX)) {
			return path.substring(0, path.length() - PortalRouting.END_SUFFIX.length());
		}
		return path;
	}

	/**
	 * The pregen target name for a world and one of its dimensions:
	 * {@code main} + {@code nether} → {@code the_nether}, {@code find} +
	 * {@code end} → {@code find_end}, {@code find} + {@code overworld} →
	 * {@code find}.
	 */
	public static String dimensionSpec(String baseWorld, String kind) {
		String base = baseWorld == null ? "main" : baseWorld.trim();
		boolean main = "main".equalsIgnoreCase(base) || "overworld".equalsIgnoreCase(base);
		if ("nether".equalsIgnoreCase(kind)) {
			return main ? "the_nether" : base + PortalRouting.NETHER_SUFFIX;
		}
		if ("end".equalsIgnoreCase(kind)) {
			return main ? "the_end" : base + PortalRouting.END_SUFFIX;
		}
		return main ? "main" : base;
	}

	private File getSaveFile(String worldName) {
		File dir = new File("config/timesmp/pregen");
		if (!dir.exists()) dir.mkdirs();
		return new File(dir, worldName + ".properties");
	}

	private void saveTaskState(PregenTask task) {
		try {
			Properties props = new Properties();
			props.setProperty("world", task.worldName);
			props.setProperty("centerX", String.valueOf(task.centerX));
			props.setProperty("centerZ", String.valueOf(task.centerZ));
			props.setProperty("radius", String.valueOf(task.radiusChunks));
			props.setProperty("currentIndex", String.valueOf(task.currentChunkIndex));
			props.setProperty("completed", String.valueOf(task.completedCount.get()));
			props.setProperty("status", task.status.name());

			try (FileWriter fw = new FileWriter(getSaveFile(task.worldName))) {
				props.store(fw, "TimeSMP Pregen State");
			}
		} catch (Exception e) {
			LOGGER.warn("Failed to save pregen state for {}: {}", task.worldName, e.getMessage());
		}
	}

	private void deleteTaskState(String worldName) {
		try {
			File f = getSaveFile(worldName);
			if (f.exists()) f.delete();
		} catch (Exception ignored) {}
	}
}
