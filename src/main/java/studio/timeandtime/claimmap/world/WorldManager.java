package studio.timeandtime.claimmap.world;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.serialization.Dynamic;
import studio.timeandtime.claimmap.ActionBar;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.ai.village.VillageSiege;
import net.minecraft.world.entity.npc.CatSpawner;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTraderSpawner;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.level.CustomSpawner;
import net.minecraft.world.level.levelgen.PatrolSpawner;
import net.minecraft.world.level.levelgen.PhantomSpawner;
import net.minecraft.world.clock.ServerClockManager;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.DataPackConfig;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.DerivedLevelData;
import net.minecraft.world.level.storage.LevelDataAndDimensions;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.WorldData;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import studio.timeandtime.claimmap.ClaimMap;
import studio.timeandtime.claimmap.ClaimMapConfig;
import studio.timeandtime.claimmap.WorldSpawnProtection;
import studio.timeandtime.claimmap.mixin.ServerLevelsAccessor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Discovers complete saves under {@code worlds/}, mounts them as additional
 * {@link ServerLevel}s on demand, and teleports players with the world name as
 * the command.
 *
 * <p>Inventory policy is deliberately <b>shared</b>: dimensions are changed but
 * the player object is not replaced, so inventory, ender chest, experience,
 * health, effects, advancements and statistics are the same in every world.
 * This is documented in {@link #inventoryPolicy()}.
 *
 * <p>All operations that touch the live level map or command tree run on the
 * server thread. HTTP callers are scheduled onto that thread and wait briefly.
 */
public final class WorldManager {
	/** The lobby spawn is a fixed contract, independent of runtime level data. */
	/** Fixed lobby spawn: feet stand directly on top of the y=-63 floor. */
	public static final BlockPos LOBBY_SPAWN = new BlockPos(0, 66, 0);
	private static final Logger LOGGER = LoggerFactory.getLogger("timesmp-worlds");
	private static final String DIMENSION_NAMESPACE = "timesmp";
	/**
	 * Real-world rate for the lobby clock: one in-game day (24000 ticks) per 24
	 * real hours. Minecraft runs 20 ticks per real second, so 24h = 1,728,000
	 * ticks. 24000 / 1728000 = 0.013888... ticks per tick.
	 */
	private static final float LOBBY_REAL_TIME_RATE = 24000f / (86400f * 20f);
	/** Re-apply the real-world lobby weather at least this often (ticks). */
	private static final long WEATHER_REAPPLY_TICKS = 600L;

	private final ClaimMapConfig config;
	private final RealWorldSync realWorld;

	public RealWorldSync realWorld() {
		return realWorld;
	}
	private final WorldScanner scanner = new WorldScanner();
	private final Map<String, WorldDefinition> worlds = new LinkedHashMap<>();
	private final Object dimensionLock = new Object();
	private volatile MinecraftServer server;
	private volatile Path directory;
	private volatile LevelStorageSource storageSource;
	private volatile boolean stopping;
	private volatile studio.timeandtime.claimmap.TeleportManager teleports;
	private int tickCounter;
	private RealWorldSync.Weather lastAppliedWeather;
	private long lastWeatherAppliedTick;

	public void attachTeleports(studio.timeandtime.claimmap.TeleportManager teleports) {
		this.teleports = teleports;
	}

	public record MainWorldPos(double x, double y, double z, float yaw, float pitch) {
	}

	private final Map<UUID, MainWorldPos> mainWorldPositions = new ConcurrentHashMap<>();
	private volatile Path positionsFile;

	public record WorldInfo(String name, String folder, WorldState state, boolean loaded, int players,
			boolean present, boolean commandAvailable, String commandConflict, String error) {
	}

	public WorldManager(ClaimMapConfig config) {
		this.config = config;
		this.realWorld = new RealWorldSync(config);
		CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) -> {
			registerAdminCommand(dispatcher);
			registerPlayerCommands(dispatcher);
		});
	}

	public String inventoryPolicy() {
		return "shared";
	}

	public static boolean isLobby(Level level) {
		if (level == null) return false;
		return level.dimension().identifier().getPath().equalsIgnoreCase("lobby")
				&& level.dimension().identifier().getNamespace().equalsIgnoreCase(DIMENSION_NAMESPACE);
	}

	/**
	 * Returns the {@link WorldConfig} for a level:
	 * <ul>
	 *   <li>a managed world (under {@code worlds/}) → its {@code world.json}</li>
	 *   <li>the main overworld → {@code world/world.json}</li>
	 *   <li>anything else (the shared Nether/End, lobby handled above, client) → {@code null}</li>
	 * </ul>
	 * A {@code null} means "no per-world rules": portals stay open.
	 */
	public WorldConfig configOf(Level level) {
		if (level == null) return null;
		synchronized (worlds) {
			for (WorldDefinition def : worlds.values()) {
				if (def.level() == level || def.netherLevel() == level || def.endLevel() == level) {
					WorldConfig cfg = def.config();
					if (cfg == null) {
						def.reloadConfig();
						cfg = def.config();
					}
					return cfg;
				}
			}
		}
		if (level.dimension() == Level.OVERWORLD
				|| level.dimension() == Level.NETHER
				|| level.dimension() == Level.END) {
			return mainWorldConfig();
		}
		return null;
	}

	/**
	 * The managed world that owns the given live level (overworld, own Nether or
	 * own End), or {@code null} for the main/vanilla dimensions.
	 */
	public WorldDefinition definitionOf(Level level) {
		if (level == null) return null;
		synchronized (worlds) {
			for (WorldDefinition def : worlds.values()) {
				if (def.level() == level || def.netherLevel() == level || def.endLevel() == level) {
					return def;
				}
			}
		}
		return null;
	}

	/** Cached config of the main (vanilla) overworld, loaded from {@code world/world.json}. */
	private volatile WorldConfig mainWorldConfig;

	/**
	 * The main overworld's per-world config ({@code <server>/world/world.json}).
	 * Missing file → all defaults (Nether/End open). Refreshed on every scan.
	 */
	public WorldConfig mainWorldConfig() {
		WorldConfig cfg = mainWorldConfig;
		return cfg != null ? cfg : reloadMainWorldConfig();
	}

	private WorldConfig reloadMainWorldConfig() {
		MinecraftServer s = server;
		if (s == null) return null;
		try {
			Path root = s.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT);
			String name = s.getWorldData().getLevelName();
			mainWorldConfig = WorldConfig.load(root, name);
		} catch (Throwable t) {
			LOGGER.warn("[worlds] Could not read main world config: {}", t.getMessage());
			mainWorldConfig = null;
		}
		return mainWorldConfig;
	}

	public boolean hasLobbyWorld() {
		synchronized (worlds) {
			WorldDefinition def = worlds.get("lobby");
			return def != null && def.present();
		}
	}

	public ServerLevel getLobbyLevel() {
		synchronized (worlds) {
			WorldDefinition def = worlds.get("lobby");
			if (def != null && def.present()) {
				if (!def.loaded()) {
					try {
						loadLocked(def);
					} catch (Exception e) {
						LOGGER.error("[worlds] Could not auto-load lobby: {}", e.getMessage());
					}
				}
				return def.level;
			}
			return null;
		}
	}

	private void checkAndPreloadLobby() {
		synchronized (worlds) {
			WorldDefinition def = worlds.get("lobby");
			if (def != null && def.present() && !def.loaded()) {
				try {
					loadLocked(def);
					LOGGER.info("[worlds] Found 'lobby' world - loaded and ready as starting lobby!");
				} catch (Exception e) {
					LOGGER.error("[worlds] Failed to auto-load 'lobby' world: {}", e.getMessage());
				}
			}
		}
	}

	public String directory() {
		Path dir = directory;
		return dir == null ? config.worldDirectory : dir.toString();
	}

	public int scanSeconds() {
		return config.worldScanSeconds;
	}

	public int idleSeconds() {
		return config.worldIdleUnloadSeconds;
	}

	public void start(MinecraftServer server) {
		this.server = server;
		this.stopping = false;
		repairLeakedGamerules(server);
		this.directory = resolveDirectory(server);
		this.storageSource = LevelStorageSource.createDefault(server.getServerDirectory());
		try {
			Files.createDirectories(directory);
		} catch (IOException e) {
			LOGGER.error("[worlds] Could not create {}: {}", directory, e.getMessage());
		}
		this.positionsFile = directory.resolve(".main_world_positions.json");
		loadMainWorldPositions();
		realWorld.start();
		scanLocked();
		if (worlds.isEmpty()) {
			tryCreateDefaultWorld("resource");
			scanLocked();
		}
		checkAndPreloadLobby();
		LOGGER.info("[worlds] Using {} ({} world(s), shared inventory)", directory, worlds.size());
	}

	private void tryCreateDefaultWorld(String name) {
		try {
			Path worldFolder = directory.resolve(name);
			if (Files.exists(worldFolder)) return;
			Files.createDirectories(worldFolder);
			Path mainLevelDat = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("level.dat");
			if (Files.exists(mainLevelDat)) {
				Files.copy(mainLevelDat, worldFolder.resolve("level.dat"));
				LOGGER.info("[worlds] Created default testing world '{}'", name);
			}
		} catch (Exception e) {
			LOGGER.warn("[worlds] Could not create default world '{}': {}", name, e.getMessage());
		}
	}

	private void loadMainWorldPositions() {
		if (positionsFile == null) return;
		// Prefer the live file. If it is missing or was cut off mid-write (the old
		// saves were a plain, non-atomic Files.writeString), fall back to the
		// backup so a restart never silently drops every saved position and
		// scatters players back to random spawns.
		if (readMainWorldPositions(positionsFile)) return;
		Path backup = mainWorldPositionsBackup();
		if (backup != null && Files.exists(backup) && readMainWorldPositions(backup)) {
			LOGGER.warn("[worlds] Recovered main world positions from {}", backup.getFileName());
		}
	}

	private boolean readMainWorldPositions(Path from) {
		if (from == null || !Files.exists(from)) return false;
		try {
			JsonObject root = JsonParser.parseString(Files.readString(from, StandardCharsets.UTF_8)).getAsJsonObject();
			for (Map.Entry<String, JsonElement> e : root.entrySet()) {
				if (!e.getValue().isJsonObject()) continue;
				JsonObject o = e.getValue().getAsJsonObject();
				UUID u = UUID.fromString(e.getKey());
				mainWorldPositions.put(u, new MainWorldPos(
						o.get("x").getAsDouble(),
						o.get("y").getAsDouble(),
						o.get("z").getAsDouble(),
						o.has("yaw") ? o.get("yaw").getAsFloat() : 0f,
						o.has("pitch") ? o.get("pitch").getAsFloat() : 0f
				));
			}
			return true;
		} catch (Exception e) {
			LOGGER.warn("[worlds] Could not read main world positions from {}: {}", from, e.getMessage());
			return false;
		}
	}

	private Path mainWorldPositionsBackup() {
		return positionsFile == null ? null
				: positionsFile.resolveSibling(positionsFile.getFileName() + ".bak");
	}

	private void saveMainWorldPositions() {
		if (positionsFile == null) return;
		try {
			JsonObject root = new JsonObject();
			for (Map.Entry<UUID, MainWorldPos> e : mainWorldPositions.entrySet()) {
				JsonObject o = new JsonObject();
				o.addProperty("x", e.getValue().x());
				o.addProperty("y", e.getValue().y());
				o.addProperty("z", e.getValue().z());
				o.addProperty("yaw", e.getValue().yaw());
				o.addProperty("pitch", e.getValue().pitch());
				root.add(e.getKey().toString(), o);
			}
			// Write beside the real file first, then move it into place, so a crash
			// in the middle of a save cannot leave a half-written JSON file behind.
			Path tmp = positionsFile.resolveSibling(positionsFile.getFileName() + ".tmp");
			Files.writeString(tmp, root.toString(), StandardCharsets.UTF_8);
			Path backup = mainWorldPositionsBackup();
			if (backup != null && Files.exists(positionsFile)) {
				try {
					Files.copy(positionsFile, backup, StandardCopyOption.REPLACE_EXISTING);
				} catch (IOException ignored) {
					// A missing backup is not fatal; the atomic move below still protects the file.
				}
			}
			try {
				Files.move(tmp, positionsFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(tmp, positionsFile, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (Exception e) {
			LOGGER.warn("[worlds] Could not save main world positions: {}", e.getMessage());
		}
	}

	/**
	 * Snapshots the position of every online player in whatever world they are in
	 * (the main world, or any managed world such as {@code find}), exactly like a
	 * disconnect does. Called only when the server stops / restarts — never on a
	 * timer. Each {@link WorldDefinition} keeps its own
	 * {@code .saved_positions.json}, so a world added later is covered
	 * automatically.
	 */
	private void captureOnlineWorldPositions() {
		MinecraftServer s = server;
		if (s == null || s.getPlayerList() == null) return;
		for (ServerPlayer player : s.getPlayerList().getPlayers()) {
			recordPlayerCurrentWorldPosition(player);
		}
	}

	public void tick() {
		MinecraftServer s = server;
		if (s == null || stopping) return;
		tickCounter++;
		int interval = Math.max(1, config.worldScanSeconds) * 20;
		if (tickCounter >= interval) {
			tickCounter = 0;
			scanLocked();
		}
		// Keep the lobby clock pinned to the external real-world time and drive
		// lobby weather from the live conditions at the configured coordinates.
		if (s.getTickCount() % 10 == 0) {
			guardLobbyMobs();
		}
		if (s.getTickCount() % 20 == 0) {
			syncLobbyClock();
			applyLobbyWeather();
		}
		int now = s.getTickCount();
		for (WorldDefinition def : new ArrayList<>(worlds.values())) {
			ServerLevel level = def.level;
			if (!def.loaded() || level == null) continue;
			if ("lobby".equalsIgnoreCase(def.name())) continue;
			if (hasPlayers(def)) {
				def.lastEmptyTick = 0L;
				continue;
			}
			if (config.worldIdleUnloadSeconds <= 0) {
				continue;
			}
			if (def.lastEmptyTick == 0L) {
				def.lastEmptyTick = now;
			} else if (now - def.lastEmptyTick >= Math.min(600, Math.max(200, config.worldIdleUnloadSeconds * 20))) {
				try {
					unloadLocked(def);
				} catch (Exception e) {
					LOGGER.warn("[worlds] Auto unload of empty world {} failed: {}", def.name(), e.getMessage());
				}
			}
		}
	}

	public void shutdown() {
		// Save every online player's position in their current world at the very
		// start of the shutdown, while every player is still connected and the
		// levels are still valid, so a restart (./r.sh, auto-restart) or a clean
		// stop always keeps the last known spawn for main and every managed world.
		captureOnlineWorldPositions();
		stopping = true;
		realWorld.stop();
		saveWorldData(server);
	}

	/** Called after MinecraftServer has closed all levels. */
	public void closeStorage() {
		for (WorldDefinition def : worlds.values()) {
			LevelStorageSource.LevelStorageAccess access = def.storageAccess;
			if (access != null) {
				try {
					WorldStoragePaths.unmarkManaged(access);
					access.close();
				} catch (IOException e) {
					LOGGER.warn("[worlds] Could not close storage for {}: {}", def.name(), e.getMessage());
				}
				def.storageAccess = null;
				def.level = null;
				def.netherLevel = null;
				def.endLevel = null;
				def.state = WorldState.UNLOADED;
			}
		}
		this.server = null;
	}

	/**
	 * Writes each loaded world's own {@code level.dat}. Called from the server
	 * save hook after chunks and the primary level.dat have been saved.
	 */
	public void saveWorldData(MinecraftServer s) {
		if (s == null) return;
		for (WorldDefinition def : new ArrayList<>(worlds.values())) {
			WorldData data = def.worldData;
			LevelStorageSource.LevelStorageAccess access = def.storageAccess;
			if (data == null || access == null) continue;
			if (def.state != WorldState.LOADED && def.state != WorldState.UNLOADING) continue;
			try {
				access.saveDataTag(data, null);
			} catch (Exception e) {
				LOGGER.warn("[worlds] Could not save level.dat for {}: {}", def.name(), e.getMessage());
			}
		}
	}

	public List<WorldInfo> snapshot() {
		List<WorldInfo> out = new ArrayList<>();
		synchronized (worlds) {
			for (WorldDefinition def : worlds.values()) {
				out.add(new WorldInfo(def.name(), def.folder().toString(), def.state(),
						def.loaded(), playerCount(def),
						def.present(), def.commandAvailable(), def.commandConflict(), def.error()));
			}
		}
		out.sort(Comparator.comparing(WorldInfo::name));
		return out;
	}

	/**
	 * Synthetic entry for the main (overworld) world, shown first in {@code /wo}.
	 * The overworld lives in the server root rather than under {@code worlds/},
	 * so it is not part of {@link #snapshot()}.
	 */
	public static final String MAIN_WORLD_NAME = "main";

	public WorldInfo mainWorldInfo() {
		MinecraftServer s = server;
		ServerLevel main = s == null ? null : s.overworld();
		int players = main == null ? 0 : main.players().size();
		return new WorldInfo(MAIN_WORLD_NAME, "world", WorldState.LOADED,
				main != null, players, true, true, null, null);
	}

	public List<WorldInfo> scanNow() throws Exception {
		return onServer(() -> {
			scanLocked();
			return snapshot();
		});
	}

	public WorldInfo load(String name) throws Exception {
		return onServer(() -> {
			WorldDefinition def = require(name);
			if (def.loaded()) return info(def);
			if (def.state == WorldState.LOADING) throw new IllegalStateException("โลกนี้กำลังโหลดอยู่");
			loadLocked(def);
			return info(def);
		});
	}

	public WorldInfo unload(String name) throws Exception {
		return onServer(() -> {
			WorldDefinition def = require(name);
			unloadLocked(def);
			return info(def);
		});
	}

	/**
	 * Loads if needed and moves one player. A web request has no player, so the
	 * caller supplies the player's name; in-game commands pass the sender.
	 */
	public WorldInfo teleport(String worldName, String playerName) throws Exception {
		return onServer(() -> {
			WorldDefinition def = require(worldName);
			MinecraftServer s = server;
			if (s == null) throw new IllegalStateException("เซิร์ฟเวอร์เกมยังไม่พร้อม");
			ServerPlayer player = s.getPlayerList().getPlayerByName(playerName);
			if (player == null) throw new IllegalArgumentException("ไม่พบผู้เล่นออนไลน์ชื่อ " + playerName);
			loadLocked(def);
			teleportLocked(player, def);
			return info(def);
		});
	}

	// ---- discovery ---------------------------------------------------------

	private void scanLocked() {
		reloadMainWorldConfig();
		Path dir = directory;
		if (dir == null) return;
		List<WorldScanner.Candidate> candidates = scanner.scan(dir);
		Set<String> seen = new HashSet<>();
		for (WorldScanner.Candidate candidate : candidates) {
			if (!candidate.valid()) {
				LOGGER.warn("[worlds] Skipping {}: {}", candidate.folder(), candidate.reason());
				continue;
			}
			if (!seen.add(candidate.name())) {
				LOGGER.warn("[worlds] Skipping {}: duplicate world name '{}'", candidate.folder(), candidate.name());
				continue;
			}
			WorldDefinition def;
			synchronized (worlds) {
				def = worlds.get(candidate.name());
				if (def == null) {
					def = new WorldDefinition(candidate.name(), candidate.folderName(), candidate.folder(),
							ResourceKey.create(Registries.DIMENSION,
									Identifier.fromNamespaceAndPath(DIMENSION_NAMESPACE, candidate.name())));
					worlds.put(def.name(), def);
				}
			}
			def.present = true;
			def.reloadConfig();
			if (!def.loaded() && def.state != WorldState.LOADING) {
				def.error = null;
				if (def.state == WorldState.ERROR) def.state = WorldState.DISCOVERED;
			}
			registerWorldCommand(def);
		}
		// A folder removed from disk must not break an already loaded world.
		List<WorldDefinition> removed = new ArrayList<>();
		synchronized (worlds) {
			for (WorldDefinition def : new ArrayList<>(worlds.values())) {
				if (seen.contains(def.name())) continue;
				def.present = false;
				if (def.loaded() || def.state == WorldState.LOADING) {
					LOGGER.warn("[worlds] Folder for loaded world {} disappeared or became invalid; keeping it loaded", def.name());
					continue;
				}
				removed.add(def);
			}
			for (WorldDefinition def : removed) worlds.remove(def.name());
		}
		for (WorldDefinition def : removed) {
			unregisterWorldCommand(def);
			LOGGER.info("[worlds] Removed missing world {}", def.name());
		}
		checkAndPreloadLobby();
	}

	private WorldDefinition require(String name) {
		synchronized (worlds) {
			WorldDefinition def = worlds.get(name.toLowerCase(java.util.Locale.ROOT));
			if (def == null) throw new IllegalArgumentException("ไม่พบโลกชื่อ " + name);
			return def;
		}
	}

	private WorldInfo info(WorldDefinition def) {
		return new WorldInfo(def.name(), def.folder().toString(), def.state(), def.loaded(),
				playerCount(def), def.present(), def.commandAvailable(),
				def.commandConflict(), def.error());
	}

	// ---- loading / unloading ----------------------------------------------

	private void loadLocked(WorldDefinition def) {
		if (def.loaded()) return;
		MinecraftServer s = server;
		if (s == null) throw new IllegalStateException("เซิร์ฟเวอร์เกมยังไม่พร้อม");
		if (!Files.isDirectory(def.folder())) {
			def.present = false;
			def.state = WorldState.ERROR;
			def.error = "ไม่พบโฟลเดอร์โลก";
			throw new IllegalStateException(def.error);
		}
		String invalid = scanner.validate(def.folder());
		if (invalid != null) {
			def.state = WorldState.ERROR;
			def.error = invalid;
			throw new IllegalStateException(invalid);
		}
		if (s.getLevel(def.dimensionKey()) != null) {
			def.state = WorldState.ERROR;
			def.error = "มีโลกที่ใช้ key นี้อยู่แล้ว";
			throw new IllegalStateException(def.error);
		}

		def.state = WorldState.LOADING;
		def.error = null;
		LevelStorageSource.LevelStorageAccess access = null;
		try {
			access = storageSource.createAccess("worlds/" + def.folderName());
			WorldStoragePaths.markManaged(access, def.name());

			Path datapacksDir = def.folder().resolve("datapacks");
			if (!Files.exists(datapacksDir)) {
				try {
					Files.createDirectories(datapacksDir);
				} catch (Exception ignored) {}
			}

			List<String> discoveredPacks = new ArrayList<>();
			if (Files.isDirectory(datapacksDir)) {
				try (var stream = Files.list(datapacksDir)) {
					for (Path p : stream.toList()) {
						String fname = p.getFileName().toString();
						if (Files.isDirectory(p) && Files.exists(p.resolve("pack.mcmeta"))) {
							discoveredPacks.add("file/" + fname);
						} else if (Files.isRegularFile(p) && fname.toLowerCase(Locale.ROOT).endsWith(".zip")) {
							discoveredPacks.add("file/" + fname);
						}
					}
				} catch (Exception e) {
					LOGGER.warn("[worlds] Could not scan datapacks in {}: {}", datapacksDir, e.getMessage());
				}
			}

			Dynamic<?> tag = access.getUnfixedDataTagWithFallback();
			int dataVersion = NbtUtils.getDataVersion(tag);
			if (DataFixers.getFileFixer().requiresFileFixing(dataVersion)) {
				access.fixAndGetSummary();
				tag = access.getUnfixedDataTagWithFallback();
			}
			Registry<LevelStem> stems = s.registryAccess().lookupOrThrow(Registries.LEVEL_STEM);
			WorldDataConfiguration dataConfig = LevelStorageSource.readDataConfig(tag);
			if (!discoveredPacks.isEmpty()) {
				List<String> enabled = new ArrayList<>(dataConfig.dataPacks().getEnabled());
				for (String packName : discoveredPacks) {
					if (!enabled.contains(packName)) {
						enabled.add(packName);
					}
				}
				dataConfig = new WorldDataConfiguration(
						new DataPackConfig(enabled, dataConfig.dataPacks().getDisabled()),
						dataConfig.enabledFeatures()
				);
				LOGGER.info("[worlds] Discovered {} custom datapack(s) for world '{}'", discoveredPacks.size(), def.name());
			}

			LevelDataAndDimensions loaded = LevelStorageSource.getLevelDataAndDimensions(access, tag,
					dataConfig, stems, s.registryAccess());
			WorldData data = loaded.worldDataAndGenSettings().data();
			LevelStem stem = loaded.dimensions().dimensions().getValue(LevelStem.OVERWORLD);
			if (stem == null) stem = stems.getValue(LevelStem.OVERWORLD);
			if (stem == null) throw new IllegalStateException("ไม่พบ LevelStem ของโลกหลัก");
			if ("lobby".equalsIgnoreCase(def.name())) {
				stem = lobbyDimensionStem(s, stem);
			} else if ("find".equalsIgnoreCase(def.name())) {
				stem = findDimensionStem(s, stem);
			}

			long seed = BiomeManager.obfuscateSeed(
					loaded.worldDataAndGenSettings().genSettings().options().seed());
			ServerLevel level = new ServerLevel(s, ((ServerLevelsAccessor) s).claimmap$executor(), access,
					data.overworldData(),
					def.dimensionKey(), stem, false, seed,
					"lobby".equalsIgnoreCase(def.name()) ? List.of() : defaultCustomSpawners(s), true);

			((ServerLevelsAccessor) s).claimmap$levels().put(def.dimensionKey(), level);
			def.storageAccess = access;
			def.worldData = data;
			def.level = level;
			def.state = WorldState.LOADED;
			def.lastEmptyTick = s.getTickCount();

			// Per-world Nether/End. A managed world can own a separate pair
			// (timesmp:<name>_nether / timesmp:<name>_end), enabled through its
			// world.json. The main world keeps the vanilla shared dimensions.
			try {
				Registry<LevelStem> worldStems = loaded.dimensions().dimensions();
				WorldConfig cfg = def.config;
				if (cfg != null && cfg.netherEnabled()) {
					def.netherLevel = createCustomLevel(def, access, data, seed, worldStems,
							LevelStem.NETHER, def.netherKey(), true);
				}
				if (cfg != null && cfg.endEnabled()) {
					def.endLevel = createCustomLevel(def, access, data, seed, worldStems,
							LevelStem.END, def.endKey(), false);
				}
			} catch (Throwable e) {
				LOGGER.error("[worlds] Could not create own Nether/End for {}: {}",
						def.name(), e.getMessage(), e);
			}

			// Lobby world: no natural mob spawning and permanently morning.
			if ("lobby".equalsIgnoreCase(def.name())) {
				s.execute(() -> applyLobbyEnvironment(level));
			}
			// Find world: make sure its own clock runs at the normal day/night
			// rate. A paused/stopped clock would freeze sky light and make the
			// surface feel like mobs never spawn.
			if ("find".equalsIgnoreCase(def.name())) {
				s.execute(() -> setupFindClock(s));
			}

			// Custom worlds behave like the main overworld when it comes to
			// phantoms, pillager patrols, village sieges, cats and wandering
			// traders: they need the same custom spawner list. The lobby stays
			// empty so no ambient/hostile mobs appear there.

			// Prepare the spawn chunk before the first teleport request.
			BlockPos spawn = spawnPos(level);
			level.getChunkSource().addTicketWithRadius(
					net.minecraft.server.level.TicketType.PLAYER_SPAWN,
					new net.minecraft.world.level.ChunkPos(spawn.getX() >> 4, spawn.getZ() >> 4), 2);
			LOGGER.info("[worlds] Loaded {} from {}", def.name(), def.folder());
		} catch (Throwable e) {
			def.state = WorldState.ERROR;
			def.error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
			def.level = null;
			def.worldData = null;
			def.storageAccess = null;
			if (access != null) {
				try {
					WorldStoragePaths.unmarkManaged(access);
					access.close();
				} catch (IOException ignored) {
					// best effort cleanup
				}
			}
			LOGGER.error("[worlds] Failed to load {}: {}", def.name(), def.error, e);
			throw new IllegalStateException("โหลดโลก " + def.name() + " ไม่สำเร็จ: " + def.error, e);
		}
	}

	/**
	 * Creates one of a managed world's own dimensions (Nether or End) on the
	 * world's storage session. The world's own {@link LevelStem} is used when
	 * available (so an imported save keeps its generator settings), otherwise
	 * the server's vanilla stem is used.
	 */
	private ServerLevel createCustomLevel(WorldDefinition def, LevelStorageSource.LevelStorageAccess access,
			WorldData data, long seed, Registry<LevelStem> worldStems,
			ResourceKey<LevelStem> stemKey, ResourceKey<Level> dimensionKey, boolean nether) {
		MinecraftServer s = server;
		LevelStem stem = worldStems == null ? null : worldStems.getValue(stemKey);
		if (stem == null) {
			Registry<LevelStem> serverStems = s.registryAccess().lookupOrThrow(Registries.LEVEL_STEM);
			stem = serverStems.getValue(stemKey);
		}
		if (stem == null) {
			throw new IllegalStateException("ไม่พบ LevelStem " + stemKey.identifier());
		}
		ServerLevel level = new ServerLevel(s, ((ServerLevelsAccessor) s).claimmap$executor(), access,
				new DerivedLevelData(data, data.overworldData()), dimensionKey, stem, false, seed,
				List.of(), false);
		((ServerLevelsAccessor) s).claimmap$levels().put(dimensionKey, level);
		try {
			level.getWorldBorder().setAbsoluteMaxSize(s.getAbsoluteMaxWorldSize());
			s.getPlayerList().addWorldborderListener(level);
		} catch (Throwable e) {
			LOGGER.warn("[worlds] Could not attach world border for {}: {}",
					dimensionKey.identifier(), e.getMessage());
		}
		LOGGER.info("[worlds] Created {} dimension {} for {}", nether ? "Nether" : "End",
				dimensionKey.identifier(), def.name());
		return level;
	}

	/**
	 * Lazily creates the world's own Nether level when its config allows it but
	 * the level has not been created yet (for example after editing world.json
	 * without unloading the world).
	 */
	public boolean ensureNether(WorldDefinition def) {
		if (def == null) return false;
		if (def.netherLevel != null) return true;
		WorldConfig cfg = def.config();
		if (cfg == null || !cfg.netherEnabled() || !def.loaded()) return false;
		synchronized (dimensionLock) {
			if (def.netherLevel != null) return true;
			if (def.level == null || def.storageAccess == null || def.worldData == null) return false;
			try {
				def.netherLevel = createCustomLevel(def, def.storageAccess, def.worldData,
						def.level.getSeed(), null, LevelStem.NETHER, def.netherKey(), true);
				return true;
			} catch (Throwable e) {
				LOGGER.error("[worlds] Could not create Nether for {}: {}", def.name(), e.getMessage(), e);
				return false;
			}
		}
	}

	/** Lazily creates the world's own End level (see {@link #ensureNether}). */
	public boolean ensureEnd(WorldDefinition def) {
		if (def == null) return false;
		if (def.endLevel != null) return true;
		WorldConfig cfg = def.config();
		if (cfg == null || !cfg.endEnabled() || !def.loaded()) return false;
		synchronized (dimensionLock) {
			if (def.endLevel != null) return true;
			if (def.level == null || def.storageAccess == null || def.worldData == null) return false;
			try {
				def.endLevel = createCustomLevel(def, def.storageAccess, def.worldData,
						def.level.getSeed(), null, LevelStem.END, def.endKey(), false);
				return true;
			} catch (Throwable e) {
				LOGGER.error("[worlds] Could not create End for {}: {}", def.name(), e.getMessage(), e);
				return false;
			}
		}
	}

	/**
	 * Lobby world rules: disable natural mob spawning, stop vanilla from
	 * advancing the weather on its own, and drive the lobby's dedicated clock
	 * (timeandtime:lobby) at real-world speed so its day/night matches the
	 * external real-world clock. The lobby uses its own world clock (isolated
	 * from the main overworld clock), so this does not affect the main world's
	 * day/night cycle. Weather is applied from {@link RealWorldSync} on the
	 * next server tick.
	 * Minecraft 26.3 renamed the old doDaylightCycle/doMobSpawning rules to
	 * advance_time/advance_weather/spawn_mobs.
	 */
	private void applyLobbyEnvironment(ServerLevel level) {
		MinecraftServer s = server;
		if (s == null || level == null) return;
		try {
			// NOTE: In Minecraft 26.3 gamerules are server-wide
			// (ServerLevel#getGameRules() delegates to MinecraftServer#getGameRules()),
			// so /gamerule commands cannot be scoped to the lobby: running
			// "gamerule spawn_mobs false" here used to disable natural mob spawning
			// in every world (including the main world). Lobby mob spawning is
			// blocked per-level by LobbySpawnMixin instead.
			CommandSourceStack source = s.createCommandSourceStack()
					.withLevel(level)
					.withSuppressedOutput();
			// Neutral starting state; the real weather is applied as soon as the
			// first external reading is available.
			s.getCommands().performPrefixedCommand(source, "weather clear");
			lastAppliedWeather = null;
			lastWeatherAppliedTick = 0L;
		} catch (Throwable e) {
			LOGGER.warn("[worlds] Could not apply lobby environment: {}", e.getMessage());
		}
		setupLobbyClock(s);
		removeLegacyLobbySupport(level);
	}

	/**
	 * Removes the invisible barrier pad that older builds placed one block above
	 * the lobby floor (a 3x3 square at y=-61). The spawn now sits directly on the
	 * real floor at y=-62, so a leftover pad would collide with the player's head
	 * and lift them into the air.
	 */
	private static void removeLegacyLobbySupport(ServerLevel level) {
		if (level == null) return;
		BlockPos old = new BlockPos(LOBBY_SPAWN.getX(), LOBBY_SPAWN.getY() + 1, LOBBY_SPAWN.getZ());
		level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_SPAWN,
				new ChunkPos(old.getX() >> 4, old.getZ() >> 4), 2);
		level.getChunkSource().getChunk(old.getX() >> 4, old.getZ() >> 4, ChunkStatus.FULL, true);
		int removed = 0;
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				BlockPos pos = new BlockPos(old.getX() + dx, old.getY(), old.getZ() + dz);
				if (level.getBlockState(pos).is(Blocks.BARRIER)) {
					level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
					removed++;
				}
			}
		}
		if (removed > 0) {
			LOGGER.info("[worlds] Removed {} leftover lobby barrier block(s) above the spawn", removed);
		}
	}

	/**
	 * Repairs gamerules that older builds disabled server-wide while trying to
	 * configure the lobby only. Minecraft 26.3 has one game-rule set per server,
	 * so "gamerule spawn_mobs false" / "gamerule advance_weather false" leaked out
	 * of the lobby and stopped natural mob spawning (day and night) and weather
	 * cycles in every world. Restore the vanilla defaults once at startup.
	 */
	private void repairLeakedGamerules(MinecraftServer s) {
		try {
			GameRules rules = s.getGameRules();
			if (!Boolean.TRUE.equals(rules.get(GameRules.SPAWN_MOBS))) {
				rules.set(GameRules.SPAWN_MOBS, true, s);
				LOGGER.warn("[worlds] Re-enabled natural mob spawning (an old lobby rule had disabled it server-wide)");
			}
			if (!Boolean.TRUE.equals(rules.get(GameRules.ADVANCE_WEATHER))) {
				rules.set(GameRules.ADVANCE_WEATHER, true, s);
				LOGGER.warn("[worlds] Re-enabled vanilla weather advancement (an old lobby rule had disabled it server-wide)");
			}
		} catch (Throwable e) {
			LOGGER.warn("[worlds] Could not repair leaked gamerules: {}", e.getMessage());
		}
	}

	/**
	 * Builds the same custom spawner list vanilla gives the overworld
	 * (phantoms, pillager patrols, village sieges, cats, wandering traders),
	 * so extra worlds such as {@code find} spawn mobs exactly like the main world.
	 */
	private List<CustomSpawner> defaultCustomSpawners(MinecraftServer s) {
		List<CustomSpawner> spawners = new ArrayList<>();
		spawners.add(new PhantomSpawner());
		spawners.add(new PatrolSpawner());
		spawners.add(new CatSpawner());
		spawners.add(new VillageSiege());
		try {
			spawners.add(new WanderingTraderSpawner(
					((studio.timeandtime.claimmap.mixin.MinecraftServerAccessor) s).claimmap$savedDataStorage()));
		} catch (Throwable e) {
			LOGGER.warn("[worlds] Could not create wandering trader spawner: {}", e.getMessage());
		}
		return spawners;
	}

	/**
	 * Keeps the lobby completely free of mobs (monsters, ambient mobs such as
	 * bats, and the decorative animals the map ships with). Natural spawn
	 * attempts are already cancelled by LobbySpawnMixin; this is a safety net
	 * for any other spawn path (spawners, commands, mods).
	 */
	private void guardLobbyMobs() {
		WorldDefinition def;
		synchronized (worlds) {
			def = worlds.get("lobby");
		}
		if (def == null || !def.loaded()) return;
		ServerLevel level = def.level;
		if (level == null) return;
		List<Entity> toRemove = new ArrayList<>();
		for (Entity entity : level.getAllEntities()) {
			if (entity instanceof Mob) {
				toRemove.add(entity);
			}
		}
		for (Entity entity : toRemove) {
			entity.discard();
		}
	}

	/**
	 * Returns a LevelStem whose dimension type is the dedicated lobby clock
	 * (timeandtime:lobby) and whose generator is THE_VOID flat generator,
	 * so the lobby's day/night is isolated from the main overworld clock,
	 * any newly explored chunks generate as pure void air (no mountains/trees),
	 * and no visible blue worldborder barrier is needed.
	 */
	private LevelStem lobbyDimensionStem(MinecraftServer s, LevelStem stem) {
		try {
			ResourceKey<DimensionType> key = ResourceKey.create(Registries.DIMENSION_TYPE,
					Identifier.fromNamespaceAndPath("timeandtime", "lobby"));
			Holder<DimensionType> holder = s.registryAccess().lookupOrThrow(Registries.DIMENSION_TYPE).getOrThrow(key);
			net.minecraft.world.level.chunk.ChunkGenerator generator = stem.generator();
			try {
				var voidPreset = s.registryAccess().lookupOrThrow(Registries.FLAT_LEVEL_GENERATOR_PRESET)
						.getOrThrow(net.minecraft.world.level.levelgen.flat.FlatLevelGeneratorPresets.THE_VOID)
						.value();
				generator = new net.minecraft.world.level.levelgen.FlatLevelSource(voidPreset.settings());
				LOGGER.info("[worlds] Lobby uses THE_VOID chunk generator (endless void outside structure, no trees)");
			} catch (Throwable e) {
				LOGGER.warn("[worlds] Could not attach THE_VOID generator to lobby: {}", e.getMessage());
			}
			LOGGER.info("[worlds] Lobby uses isolated dimension type timeandtime:lobby (own world clock)");
			return new LevelStem(holder, generator);
		} catch (Throwable e) {
			LOGGER.warn("[worlds] Could not apply isolated lobby dimension type: {}", e.getMessage());
			return stem;
		}
	}

	/**
	 * Returns a LevelStem whose dimension type is the dedicated find clock
	 * (timeandtime:find), so the find world's day/night is isolated from the main
	 * overworld clock and runs independently.
	 */
	private LevelStem findDimensionStem(MinecraftServer s, LevelStem stem) {
		try {
			ResourceKey<DimensionType> key = ResourceKey.create(Registries.DIMENSION_TYPE,
					Identifier.fromNamespaceAndPath("timeandtime", "find"));
			Holder<DimensionType> holder = s.registryAccess().lookupOrThrow(Registries.DIMENSION_TYPE).getOrThrow(key);
			LOGGER.info("[worlds] Find world uses isolated dimension type timeandtime:find (own world clock)");
			return new LevelStem(holder, stem.generator());
		} catch (Throwable e) {
			LOGGER.warn("[worlds] Could not apply isolated find dimension type: {}", e.getMessage());
			return stem;
		}
	}

	/**
	 * Configures the lobby's dedicated clock to advance at real-world speed and
	 * starts it at the current external real-world time of day.
	 */
	private void setupLobbyClock(MinecraftServer s) {
		if (s == null) return;
		try {
			ServerClockManager clockManager = s.clockManager();
			Holder<WorldClock> clock = lobbyClockHolder(s);
			clockManager.setPaused(clock, false);
			clockManager.setRate(clock, LOBBY_REAL_TIME_RATE);
			clockManager.setTotalTicks(clock, realWorldLobbyTicks());
			LOGGER.info("[worlds] Lobby clock set to real-world time ({} in {}, source: {})",
					realWorld.now().toLocalTime().withNano(0), realWorld.zone(), realWorld.timeSource());
		} catch (Throwable e) {
			LOGGER.warn("[worlds] Could not set lobby real-world clock: {}", e.getMessage());
		}
	}

	/**
	 * Keeps the find world's dedicated clock running at the vanilla day/night
	 * rate. Without this, a clock that starts paused freezes sky light and the
	 * surface never gets dark enough for hostile mobs to spawn.
	 */
	private void setupFindClock(MinecraftServer s) {
		if (s == null) return;
		try {
			ResourceKey<WorldClock> key = ResourceKey.create(Registries.WORLD_CLOCK,
					Identifier.fromNamespaceAndPath("timeandtime", "find"));
			Holder<WorldClock> clock = s.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK).getOrThrow(key);
			ServerClockManager clockManager = s.clockManager();
			clockManager.setPaused(clock, false);
			clockManager.setRate(clock, 1.0f);
			LOGGER.info("[worlds] Find clock set to normal day/night rate (unpaused)");
		} catch (Throwable e) {
			LOGGER.warn("[worlds] Could not configure find clock: {}", e.getMessage());
		}
	}

	/** Corrects the lobby clock's drift so it stays pinned to the external real time. */
	private void syncLobbyClock() {
		MinecraftServer s = server;
		if (s == null || stopping || !hasLobbyWorld()) return;
		try {
			ServerClockManager clockManager = s.clockManager();
			Holder<WorldClock> clock = lobbyClockHolder(s);
			clockManager.setTotalTicks(clock, realWorldLobbyTicks());
		} catch (Throwable ignored) {
			// best effort; the clock keeps its last known real time
		}
	}

	/**
	 * Sends the real-world weather fetched by {@link RealWorldSync} ONLY to
	 * players currently inside the lobby (via per-player weather packets),
	 * without mutating the server-wide vanilla weather shared by main/find.
	 */
	private void applyLobbyWeather() {
		if (!config.lobbyWeather) return;
		MinecraftServer s = server;
		if (s == null || stopping) return;
		WorldDefinition def;
		synchronized (worlds) {
			def = worlds.get("lobby");
		}
		if (def == null || !def.loaded()) return;
		ServerLevel level = def.level;
		if (level == null) return;
		RealWorldSync.Weather next = realWorld.weather();
		if (!realWorld.weatherKnown()) return;
		boolean changed = next != lastAppliedWeather || lastWeatherAppliedTick == 0L;
		if (!changed && s.getTickCount() - lastWeatherAppliedTick < 100L) {
			return;
		}
		try {
			float rainLevel = next == RealWorldSync.Weather.CLEAR ? 0.0f : 1.0f;
			float thunderLevel = next == RealWorldSync.Weather.THUNDER ? 1.0f : 0.0f;
			var statePkt = new net.minecraft.network.protocol.game.ClientboundGameEventPacket(
					next == RealWorldSync.Weather.CLEAR
							? net.minecraft.network.protocol.game.ClientboundGameEventPacket.STOP_RAINING
							: net.minecraft.network.protocol.game.ClientboundGameEventPacket.START_RAINING,
					0.0f);
			var rainPkt = new net.minecraft.network.protocol.game.ClientboundGameEventPacket(
					net.minecraft.network.protocol.game.ClientboundGameEventPacket.RAIN_LEVEL_CHANGE,
					rainLevel);
			var thunderPkt = new net.minecraft.network.protocol.game.ClientboundGameEventPacket(
					net.minecraft.network.protocol.game.ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE,
					thunderLevel);
			for (ServerPlayer sp : level.players()) {
				sp.connection.send(statePkt);
				sp.connection.send(rainPkt);
				sp.connection.send(thunderPkt);
			}
			lastAppliedWeather = next;
			lastWeatherAppliedTick = s.getTickCount();
			if (changed) {
				LOGGER.info("[worlds] Lobby-only weather set to {} (real weather code {})", next, realWorld.weatherCode());
			}
		} catch (Throwable e) {
			LOGGER.warn("[worlds] Could not apply lobby weather: {}", e.getMessage());
		}
	}

	private Holder<WorldClock> lobbyClockHolder(MinecraftServer s) {
		ResourceKey<WorldClock> key = ResourceKey.create(Registries.WORLD_CLOCK,
				Identifier.fromNamespaceAndPath("timeandtime", "lobby"));
		return s.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK).getOrThrow(key);
	}

	/**
	 * Maps the current external real-world time of day to in-game ticks.
	 * Minecraft day time is 0-23999 where 0 = 06:00 (sunrise), 6000 = noon,
	 * 12000 = 18:00 and 18000 = midnight. Convert the real local time of day
	 * accordingly (real 00:00 -> 18000, real 06:00 -> 0, real 14:26 -> ~8433).
	 */
	private long realWorldLobbyTicks() {
		long nanoOfDay = realWorld.now().toLocalTime().toNanoOfDay();
		double mcHours = (nanoOfDay / 3_600_000_000_000.0 - 6.0 + 24.0) % 24.0;
		return Math.round(mcHours / 24.0 * 24000.0);
	}

	/**
	 * Whether any player currently lives in this world, in the overworld or in
	 * one of its own Nether/End dimensions. An empty overworld alone does not
	 * mean the world is unused.
	 */
	private static boolean hasPlayers(WorldDefinition def) {
		ServerLevel level = def.level;
		if (level != null && !level.players().isEmpty()) return true;
		if (def.netherLevel != null && !def.netherLevel.players().isEmpty()) return true;
		if (def.endLevel != null && !def.endLevel.players().isEmpty()) return true;
		return false;
	}

	/**
	 * Number of players in this world, counting its overworld and any own
	 * Nether/End dimensions it has open.
	 */
	private static int playerCount(WorldDefinition def) {
		ServerLevel level = def.level;
		int count = level == null ? 0 : level.players().size();
		if (def.netherLevel != null) count += def.netherLevel.players().size();
		if (def.endLevel != null) count += def.endLevel.players().size();
		return count;
	}

	private void unloadLocked(WorldDefinition def) {
		if (!def.loaded()) return;
		ServerLevel level = def.level;
		if (level == null) return;
		if (hasPlayers(def)) {
			throw new IllegalStateException("ยังมีผู้เล่นอยู่ในโลกนี้");
		}
		def.state = WorldState.UNLOADING;
		try {
			level.save(null, true, false);
			unloadCustomLevel(def.netherLevel, def.netherKey());
			unloadCustomLevel(def.endLevel, def.endKey());
			def.netherLevel = null;
			def.endLevel = null;
			if (def.worldData != null && def.storageAccess != null) {
				def.storageAccess.saveDataTag(def.worldData, null);
			}
			((ServerLevelsAccessor) server).claimmap$levels().remove(def.dimensionKey(), level);
			level.close();
			if (def.storageAccess != null) {
				WorldStoragePaths.unmarkManaged(def.storageAccess);
				def.storageAccess.close();
			}
			def.level = null;
			def.storageAccess = null;
			def.worldData = null;
			def.state = WorldState.UNLOADED;
			LOGGER.info("[worlds] Unloaded {}", def.name());
		} catch (Exception e) {
			def.state = WorldState.ERROR;
			def.error = "ปิดโลกไม่สำเร็จ: " + e.getMessage();
			LOGGER.error("[worlds] Failed to unload {}", def.name(), e);
			throw new IllegalStateException(def.error, e);
		}
	}

	/** Saves and removes one of a managed world's own Nether/End levels. */
	private void unloadCustomLevel(ServerLevel level, ResourceKey<Level> key) {
		if (level == null) return;
		try {
			level.save(null, true, false);
			((ServerLevelsAccessor) server).claimmap$levels().remove(key, level);
			level.close();
		} catch (Exception e) {
			LOGGER.warn("[worlds] Could not close dimension {}: {}", key.identifier(), e.getMessage());
		}
	}

	private void teleportLocked(ServerPlayer player, WorldDefinition def) {
		if (teleports != null) {
			teleports.startWarmup(player, Component.literal("โลก " + def.name()), () -> executeTeleportLocked(player, def));
		} else {
			executeTeleportLocked(player, def);
		}
	}

	public void recordPlayerCurrentWorldPosition(ServerPlayer player) {
		if (server == null || player == null) return;
		ServerLevel currentLevel = player.level();
		if (currentLevel == server.overworld()) {
			recordMainWorldPosition(player);
			return;
		}
		if (isLobby(currentLevel)) return;
		for (WorldDefinition def : worlds.values()) {
			if (def.level == currentLevel) {
				def.recordPosition(player.getUUID(), player.getX(), player.getY(), player.getZ(),
						player.getYRot(), player.getXRot());
				break;
			}
		}
	}

	public void clearPlayerWorldPositionOnDeath(ServerPlayer player) {
		if (server == null || player == null) return;
		ServerLevel deathLevel = player.level();
		if (deathLevel == server.overworld()) {
			clearMainWorldPosition(player.getUUID());
			return;
		}
		for (WorldDefinition def : worlds.values()) {
			if (def.level == deathLevel) {
				def.clearSavedPosition(player.getUUID());
				break;
			}
		}
	}

	public void recordMainWorldPosition(ServerPlayer player) {
		if (server != null && player != null && player.level() == server.overworld()) {
			mainWorldPositions.put(player.getUUID(), new MainWorldPos(
					player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot()));
			saveMainWorldPositions();
		}
	}

	public void clearMainWorldPosition(UUID uuid) {
		if (uuid != null) {
			mainWorldPositions.remove(uuid);
			saveMainWorldPositions();
		}
	}

	public boolean hasMainWorldPosition(UUID uuid) {
		return uuid != null && mainWorldPositions.containsKey(uuid);
	}

	private void executeTeleportLocked(ServerPlayer player, WorldDefinition def) {
		if (def.level == null) {
			try {
				loadLocked(def);
			} catch (Exception e) {
				throw new IllegalStateException("โหลดโลกไม่สำเร็จ: " + e.getMessage(), e);
			}
		}
		ServerLevel destination = def.level;
		if (destination == null) throw new IllegalStateException("โลกยังโหลดไม่เสร็จ");

		// Remember where player was before teleporting
		recordPlayerCurrentWorldPosition(player);

		WorldConfig worldCfg = def.config();
		if (worldCfg == null) {
			def.reloadConfig();
			worldCfg = def.config();
		}

		if ("lobby".equalsIgnoreCase(def.name())) {
			BlockPos sp = spawnPos(destination);
			Vec3 target = new Vec3(sp.getX() + 0.5, sp.getY(), sp.getZ() + 0.5);
			float spawnYaw = lobbySpawnYaw();
			float spawnPitch = lobbySpawnPitch();
			TeleportTransition transition = new TeleportTransition(destination, target, Vec3.ZERO,
					spawnYaw, spawnPitch, Set.of(), TeleportTransition.PLACE_PORTAL_TICKET);
			ServerPlayer moved = player.teleport(transition);
			if (moved == null) {
				player.teleportTo(destination, target.x, target.y, target.z, Set.of(), spawnYaw, spawnPitch, true);
				moved = player;
			}
			if (!moved.permissions().hasPermission(Permissions.COMMANDS_ADMIN)) {
				moved.setGameMode(worldCfg.gameMode());
			}
			if (ClaimMap.instance() != null && ClaimMap.instance().spawnProtection() != null) {
				ClaimMap.instance().spawnProtection().clearProtection(moved);
				// /lobby must verify that the client actually accepted the exact
				// lobby spawn; the /lobby path had no retry before.
				ClaimMap.instance().spawnProtection().verifyLobbySpawn(moved, 40L);
			}
			ActionBar.send(moved, "ย้ายไปโลก Lobby (พิมพ์ /main เพื่อไปโลกหลัก) แล้ว");
			return;
		}

		SavedPos saved = def.getSavedPosition(player.getUUID());
		Vec3 target;
		float targetYaw = player.getYRot();
		float targetPitch = player.getXRot();
		boolean isFirstTimeRandom = false;

		if (saved != null) {
			target = new Vec3(saved.x(), saved.y(), saved.z());
			targetYaw = saved.yaw();
			targetPitch = saved.pitch();
		} else {
			BlockPos sp = spawnPos(destination);
			int rx = sp.getX();
			int rz = sp.getZ();
			int ry = sp.getY();
			boolean isRandom = worldCfg.randomSpawn();
			if (isRandom) {
				int rad = worldCfg.randomSpawnRadius();
				BlockPos safePos = WorldSpawnProtection.findSafeSpawnLocation(destination, -rad, rad, -rad, rad);
				if (safePos != null) {
					rx = safePos.getX();
					ry = safePos.getY();
					rz = safePos.getZ();
					isFirstTimeRandom = true;
				}
			}
			target = new Vec3(rx + 0.5, Math.max(ry, destination.getMinY() + 1), rz + 0.5);
			// Save the initial spawn position so they don't get randomly scattered on simple reconnects
			def.recordPosition(player.getUUID(), target.x, target.y, target.z, targetYaw, targetPitch);
		}

		TeleportTransition transition = new TeleportTransition(destination, target, Vec3.ZERO,
				targetYaw, targetPitch, Set.of(), TeleportTransition.PLACE_PORTAL_TICKET);
		ServerPlayer moved = player.teleport(transition);
		if (moved == null) {
			player.teleportTo(destination, target.x, target.y, target.z, Set.of(), targetYaw, targetPitch, true);
			moved = player;
		}
		if (!moved.permissions().hasPermission(Permissions.COMMANDS_ADMIN)) {
			moved.setGameMode(worldCfg.gameMode());
		}
		if (ClaimMap.instance() != null && ClaimMap.instance().spawnProtection() != null) {
			ClaimMap.instance().spawnProtection().grantProtection(moved);
		}
		if (isFirstTimeRandom) {
			ActionBar.send(moved, "ย้ายไปโลก " + def.name() + " (พิกัดสุ่ม " + (int) target.x + ", " + (int) target.y + ", " + (int) target.z + ") พร้อมรับการคุ้มครอง 30 วินาที");
		} else {
			ActionBar.send(moved, "ย้ายไปโลก " + def.name() + " พร้อมรับการคุ้มครอง 30 วินาที");
		}
	}

	public void teleportToMainWorld(ServerPlayer player) {
		MinecraftServer s = server;
		if (s == null) throw new IllegalStateException("เซิร์ฟเวอร์ยังไม่พร้อม");
		ServerLevel mainWorld = s.overworld();
		if (player.level() == mainWorld) {
			player.sendSystemMessage(Component.literal("คุณอยู่ในโลกหลักอยู่แล้ว"));
			return;
		}
		if (teleports != null) {
			teleports.startWarmup(player, Component.literal("โลกหลัก"), () -> executeTeleportToMainWorld(player));
		} else {
			executeTeleportToMainWorld(player);
		}
	}

	private void executeTeleportToMainWorld(ServerPlayer player) {
		MinecraftServer s = server;
		if (s == null) return;
		// Remember where player was before teleporting to main world
		recordPlayerCurrentWorldPosition(player);
		ServerLevel mainWorld = s.overworld();
		MainWorldPos saved = mainWorldPositions.get(player.getUUID());
		Vec3 target;
		float yaw = 0f;
		float pitch = 0f;
		boolean firstTime = (saved == null);
		if (saved != null) {
			target = new Vec3(saved.x(), saved.y(), saved.z());
			yaw = saved.yaw();
			pitch = saved.pitch();
		} else {
			BlockPos safePos = WorldSpawnProtection.findSafeSpawnLocation(mainWorld, -5000, 5000, -5000, 5000);
			target = new Vec3(safePos.getX() + 0.5, safePos.getY(), safePos.getZ() + 0.5);
			mainWorldPositions.put(player.getUUID(), new MainWorldPos(target.x, target.y, target.z, 0f, 0f));
			saveMainWorldPositions();
		}
		TeleportTransition transition = new TeleportTransition(mainWorld, target, Vec3.ZERO,
				yaw, pitch, Set.of(), TeleportTransition.PLACE_PORTAL_TICKET);
		ServerPlayer moved = player.teleport(transition);
		if (moved == null) throw new IllegalStateException("ย้ายผู้เล่นไม่สำเร็จ");
		if (moved.gameMode.getGameModeForPlayer() == GameType.ADVENTURE) {
			moved.setGameMode(GameType.SURVIVAL);
		}
		if (ClaimMap.instance() != null && ClaimMap.instance().spawnProtection() != null) {
			ClaimMap.instance().spawnProtection().grantProtection(moved);
		}
		ActionBar.send(moved, firstTime
				? "ยินดีต้อนรับสู่โลกหลัก (พิกัดสุ่ม " + (int)target.x + ", " + (int)target.y + ", " + (int)target.z + ") พร้อมรับการคุ้มครอง 30 วินาที"
				: "กลับสู่โลกหลักที่ตำแหน่งเดิมแล้ว (พิกัด " + (int)target.x + ", " + (int)target.y + ", " + (int)target.z + ") พร้อมรับการคุ้มครอง 30 วินาที");
	}

	public WorldInfo createWorld(String name) throws Exception {
		return onServer(() -> {
			String cleanName = name.toLowerCase(Locale.ROOT).trim();
			if (!WorldScanner.SAFE_NAME.matcher(cleanName).matches()) {
				throw new IllegalArgumentException("ชื่อโลกไม่ถูกต้อง (ต้องเป็น a-z, 0-9, _ หรือ - และยาวไม่เกิน 32)");
			}
			Path worldFolder = directory.resolve(cleanName);
			if (Files.exists(worldFolder)) {
				throw new IllegalStateException("มีโฟลเดอร์โลกชื่อ " + cleanName + " อยู่แล้ว");
			}
			Files.createDirectories(worldFolder);
			Path mainLevelDat = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("level.dat");
			if (Files.exists(mainLevelDat)) {
				Files.copy(mainLevelDat, worldFolder.resolve("level.dat"));
			}
			Path mainSettings = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("data/minecraft/world_gen_settings.dat");
			if (Files.exists(mainSettings)) {
				Path destSettingsDir = worldFolder.resolve("data/minecraft");
				Files.createDirectories(destSettingsDir);
				Files.copy(mainSettings, destSettingsDir.resolve("world_gen_settings.dat"));
			}
			scanLocked();
			WorldDefinition def = require(cleanName);
			return info(def);
		});
	}

	/**
	 * Yaw (degrees) the player should face when entering the lobby. Derived from
	 * {@code lobbyFacingTarget*} unless an explicit override is configured (the
	 * default points at the carpet house / item-frame wall east of the spawn).
	 */
	public float lobbySpawnYaw() {
		if (config != null && config.lobbyFacingYaw != null && !config.lobbyFacingYaw.isBlank()) {
			try {
				return Float.parseFloat(config.lobbyFacingYaw.trim());
			} catch (NumberFormatException ignored) {
				// fall through to the derived value
			}
		}
		int tx = config != null ? config.lobbyFacingTargetX : LOBBY_SPAWN.getX();
		int tz = config != null ? config.lobbyFacingTargetZ : LOBBY_SPAWN.getZ();
		double dx = (tx + 0.5) - (LOBBY_SPAWN.getX() + 0.5);
		double dz = (tz + 0.5) - (LOBBY_SPAWN.getZ() + 0.5);
		if (dx == 0.0 && dz == 0.0) return 0f;
		// Minecraft yaw: 0 = south (+Z), -90 = east (+X), 180 = north (-Z).
		return (float) Math.toDegrees(Math.atan2(-dx, dz));
	}

	/** Pitch (degrees) the player should look when entering the lobby. */
	public float lobbySpawnPitch() {
		if (config != null && config.lobbyFacingPitch != null && !config.lobbyFacingPitch.isBlank()) {
			try {
				return Float.parseFloat(config.lobbyFacingPitch.trim());
			} catch (NumberFormatException ignored) {
				// fall through to the derived value
			}
		}
		if (config == null) return 0f;
		int tx = config.lobbyFacingTargetX;
		int tz = config.lobbyFacingTargetZ;
		double dx = (tx + 0.5) - (LOBBY_SPAWN.getX() + 0.5);
		double dz = (tz + 0.5) - (LOBBY_SPAWN.getZ() + 0.5);
		double horizontal = Math.sqrt(dx * dx + dz * dz);
		if (horizontal < 1.0e-6) return 0f;
		// Eye height above the feet; positive pitch looks down in Minecraft.
		double dy = config.lobbyFacingTargetY - (LOBBY_SPAWN.getY() + 1.62);
		return (float) -Math.toDegrees(Math.atan2(dy, horizontal));
	}

	private BlockPos spawnPos(ServerLevel level) {
		if (isLobby(level)) return findSafeLobbySpawn(level);
		BlockPos pos = level.getRespawnData().pos();
		if (pos == null) pos = new BlockPos(0, 64, 0);
		int cx = pos.getX() >> 4;
		int cz = pos.getZ() >> 4;
		level.getChunkSource().addTicketWithRadius(TicketType.PLAYER_SPAWN, new ChunkPos(cx, cz), 2);
		ChunkAccess chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, true);
		int targetY = pos.getY();
		if (chunk != null) {
			int surfaceY = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX() & 15, pos.getZ() & 15);
			if (surfaceY > level.getMinY() + 5) {
				targetY = Math.max(pos.getY(), surfaceY + 1);
			}
			while (targetY < level.getMaxY() - 2) {
				BlockState feet = chunk.getBlockState(new BlockPos(pos.getX(), targetY, pos.getZ()));
				BlockState head = chunk.getBlockState(new BlockPos(pos.getX(), targetY + 1, pos.getZ()));
				if ((feet.isAir() || !feet.isSolid()) && (head.isAir() || !head.isSolid())) {
					break;
				}
				targetY++;
			}
		}
		if (targetY <= level.getMinY() + 5) targetY = 64;
		return new BlockPos(pos.getX(), targetY, pos.getZ());
	}

	/**
	 * Returns a safe standing position inside the lobby map.
	 *
	 * <p>The lobby is a bottom-of-the-world void map (min_y = -64), so a wrong Y
	 * means the player falls into the void or drops from a great height. This
	 * method only uses the map's own spawn column, keeps the chunk loaded and
	 * searches for a spot with solid ground underneath and two free blocks for
	 * the player, never falling back to an arbitrary Y like 64.
	 */
	public static BlockPos findSafeLobbySpawn(ServerLevel lobby) {
		if (lobby == null) return BlockPos.ZERO;
		BlockPos base = LOBBY_SPAWN;
		int x = base.getX();
		int z = base.getZ();
		int cx = x >> 4;
		int cz = z >> 4;
		lobby.getChunkSource().addTicketWithRadius(TicketType.PLAYER_SPAWN, new ChunkPos(cx, cz), 3);
		ChunkAccess chunk = lobby.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, true);
		int minY = lobby.getMinY();
		int maxY = lobby.getMaxY();
		int fallbackY = Math.max(minY + 2, Math.min(base.getY(), maxY - 3));
		if (chunk == null) {
			return new BlockPos(x, fallbackY, z);
		}
		// Honour the map's spawn exactly when the feet/head blocks are clear.
		// The lobby spawn is (0,-62,0), standing on the y=-63 floor.
		if (isClearAt(chunk, x, base.getY(), z)) {
			return new BlockPos(x, base.getY(), z);
		}
		// First look upward from the map's spawn height (the floor is usually just
		// below it), then downward as a last resort. This avoids spawning on top
		// of trees or roofs that the column may contain.
		for (int y = Math.max(base.getY(), minY + 2); y < maxY - 2; y++) {
			if (isSafeStandingSpot(chunk, x, y, z)) return new BlockPos(x, y, z);
		}
		for (int y = Math.min(base.getY(), maxY - 3); y > minY; y--) {
			if (isSafeStandingSpot(chunk, x, y, z)) return new BlockPos(x, y, z);
		}
		return new BlockPos(x, fallbackY, z);
	}

	private static boolean isClearAt(ChunkAccess chunk, int x, int y, int z) {
		BlockState feet = chunk.getBlockState(new BlockPos(x, y, z));
		BlockState head = chunk.getBlockState(new BlockPos(x, y + 1, z));
		return (feet.isAir() || !feet.isSolid()) && feet.getFluidState().isEmpty()
				&& (head.isAir() || !head.isSolid()) && head.getFluidState().isEmpty();
	}

	private static boolean isSafeStandingSpot(ChunkAccess chunk, int x, int y, int z) {
		BlockState feet = chunk.getBlockState(new BlockPos(x, y, z));
		BlockState head = chunk.getBlockState(new BlockPos(x, y + 1, z));
		BlockState floor = chunk.getBlockState(new BlockPos(x, y - 1, z));
		if (!feet.isAir() && feet.isSolid()) return false;
		if (!head.isAir() && head.isSolid()) return false;
		if (feet.getFluidState().isEmpty() == false) return false;
		if (head.getFluidState().isEmpty() == false) return false;
		return floor.isSolid();
	}

	// ---- commands ----------------------------------------------------------

	private void registerAdminCommand(CommandDispatcher<CommandSourceStack> dispatcher) {
		if (dispatcher.getRoot().getChild("worlds") != null) {
			LOGGER.warn("[worlds] /worlds is already registered by another mod; admin UI remains available");
			return;
		}
		LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal("worlds")
				.requires(src -> src.permissions().hasPermission(Permissions.COMMANDS_ADMIN));
		root.then(Commands.literal("list").executes(ctx -> listCommand(ctx.getSource())));
		root.then(Commands.literal("scan").executes(ctx -> scanCommand(ctx.getSource())));
		root.then(Commands.literal("spawncheck").executes(ctx -> spawnCheckCommand(ctx.getSource())));
		dispatcher.register(root);
	}

	private void registerWorldCommand(WorldDefinition def) {
		MinecraftServer s = server;
		if (s == null || !config.worldPlayerCommands) return;
		if (def.commandAvailable && s.getCommands().getDispatcher().getRoot().getChild(def.name()) != null) {
			return;
		}
		CommandDispatcher<CommandSourceStack> dispatcher = s.getCommands().getDispatcher();
		CommandNode<CommandSourceStack> existing = dispatcher.getRoot().getChild(def.name());
		if (existing != null) {
			if (studio.timeandtime.claimmap.CommandFilter.ALLOWED_MOD_COMMANDS.contains(def.name().toLowerCase(Locale.ROOT))
					|| "worlds".equalsIgnoreCase(def.name())) {
				boolean alreadyReported = def.commandConflict != null;
				def.commandAvailable = false;
				def.commandConflict = "ชื่อซ้ำกับคำสั่งหลักของเซิร์ฟเวอร์";
				if (!alreadyReported) {
					LOGGER.warn("[worlds] /{} conflicts with a core TimeSMP command", def.name());
				}
				return;
			}
			removeCommandNode(dispatcher.getRoot(), def.name());
		}
		dispatcher.register(Commands.literal(def.name()).executes(ctx -> {
			ServerPlayer player = ctx.getSource().getPlayer();
			if (player == null) {
				ctx.getSource().sendFailure(Component.literal("คำสั่งนี้ใช้ได้เฉพาะผู้เล่นในเกม"));
				return 0;
			}
			try {
				loadLocked(def);
				teleportLocked(player, def);
				return 1;
			} catch (Exception e) {
				ctx.getSource().sendFailure(Component.literal(e.getMessage()));
				return 0;
			}
		}));
		def.commandAvailable = true;
		def.commandConflict = null;
		sendCommands();
	}

	public static void removeCommandNode(CommandNode<?> node, String name) {
		try {
			java.lang.reflect.Field childrenField = CommandNode.class.getDeclaredField("children");
			childrenField.setAccessible(true);
			((Map<?, ?>) childrenField.get(node)).remove(name);

			java.lang.reflect.Field literalsField = CommandNode.class.getDeclaredField("literals");
			literalsField.setAccessible(true);
			((Map<?, ?>) literalsField.get(node)).remove(name);

			java.lang.reflect.Field argumentsField = CommandNode.class.getDeclaredField("arguments");
			argumentsField.setAccessible(true);
			((Map<?, ?>) argumentsField.get(node)).remove(name);
		} catch (Exception e) {
			LOGGER.warn("[worlds] Failed to remove command node {}: {}", name, e.getMessage());
		}
	}

	private void registerPlayerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal("main").executes(ctx -> {
			ServerPlayer p = ctx.getSource().getPlayer();
			if (p == null) {
				ctx.getSource().sendFailure(Component.literal("คำสั่งนี้ใช้ได้เฉพาะผู้เล่น"));
				return 0;
			}
			teleportToMainWorld(p);
			return 1;
		}));

		dispatcher.register(Commands.literal("wo")
				.executes(ctx -> runWorldSelect(ctx.getSource(), ""))
				.then(Commands.argument("query", StringArgumentType.greedyString())
						.executes(ctx -> runWorldSelect(ctx.getSource(),
								StringArgumentType.getString(ctx, "query")))));
	}

	private int runWorldSelect(CommandSourceStack source, String query) {
		ServerPlayer player = source.getPlayer();
		if (player != null) {
			WorldSelectGui.open(player, this, config, query, 0);
			return 1;
		}
		for (Component line : WorldSelectGui.textList(this, query)) {
			source.sendSuccess(() -> line, false);
		}
		return 1;
	}

	private int createCommand(CommandSourceStack source, String name) {
		try {
			WorldInfo info = createWorld(name);
			source.sendSuccess(() -> Component.literal("สร้างโลก " + info.name() + " สำเร็จแล้ว พิมพ์ /" + info.name() + " เพื่อย้ายไป"), true);
			return 1;
		} catch (Exception e) {
			source.sendFailure(Component.literal("สร้างโลกไม่สำเร็จ: " + e.getMessage()));
			return 0;
		}
	}

	private void unregisterWorldCommand(WorldDefinition def) {
		MinecraftServer s = server;
		if (s == null || !def.commandAvailable) return;
		CommandDispatcher<CommandSourceStack> dispatcher = s.getCommands().getDispatcher();
		removeCommandNode(dispatcher.getRoot(), def.name());
		def.commandAvailable = false;
		sendCommands();
	}

	private void sendCommands() {
		MinecraftServer s = server;
		if (s == null || s.getPlayerList() == null) return;
		for (ServerPlayer player : s.getPlayerList().getPlayers()) {
			s.getCommands().sendCommands(player);
		}
	}

	private int listCommand(CommandSourceStack source) {
		List<WorldInfo> infos = snapshot();
		if (infos.isEmpty()) {
			source.sendSuccess(() -> Component.literal("ไม่พบโลกใน " + directory()), false);
			return 0;
		}
		for (WorldInfo info : infos) {
			source.sendSuccess(() -> Component.literal(String.format("%s | %s | %s | ผู้เล่น %d",
					info.name(), info.state(), info.loaded() ? "โหลดแล้ว" : "ยังไม่โหลด",
					info.players())), false);
		}
		return infos.size();
	}

	private int scanCommand(CommandSourceStack source) {
		MinecraftServer s = server;
		if (s == null) {
			source.sendFailure(Component.literal("เซิร์ฟเวอร์เกมยังไม่พร้อม"));
			return 0;
		}
		// Registering roots touches the command tree; do it after this command
		// returns instead of mutating the tree while Brigadier is executing it.
		s.execute(() -> {
			try {
				scanLocked();
				source.sendSuccess(() -> Component.literal("สแกน worlds แล้ว: " + worlds.size() + " โลก"), false);
			} catch (Exception e) {
				source.sendFailure(Component.literal(e.getMessage()));
			}
		});
		return 1;
	}

	/**
	 * {@code /worlds spawncheck}: a read-only diagnostic for "mobs will not spawn".
	 * Reports the server-wide spawn rules and difficulty, then for every loaded
	 * level the live mob/monster counts, clock time and player count.
	 */
	private int spawnCheckCommand(CommandSourceStack source) {
		MinecraftServer s = server;
		if (s == null) {
			source.sendFailure(Component.literal("เซิร์ฟเวอร์เกมยังไม่พร้อม"));
			return 0;
		}
		GameRules rules = s.getGameRules();
		boolean spawnMobs = Boolean.TRUE.equals(rules.get(GameRules.SPAWN_MOBS));
		boolean spawnMonsters = Boolean.TRUE.equals(rules.get(GameRules.SPAWN_MONSTERS));
		boolean spawnerBlocks = Boolean.TRUE.equals(rules.get(GameRules.SPAWNER_BLOCKS_WORK));
		source.sendSuccess(() -> Component.literal("§6[mobcheck] spawn_mobs=" + spawnMobs
				+ " spawn_monsters=" + spawnMonsters
				+ " spawner_blocks_work=" + spawnerBlocks
				+ " difficulty=" + s.getWorldData().getDifficulty()), false);

		List<ServerLevel> levels = new ArrayList<>();
		if (s.overworld() != null) levels.add(s.overworld());
		ServerLevel lobbyLevel = getLobbyLevel();
		if (lobbyLevel != null && !levels.contains(lobbyLevel)) levels.add(lobbyLevel);
		synchronized (worlds) {
			for (WorldDefinition def : worlds.values()) {
				if (def.level != null && !levels.contains(def.level)) levels.add(def.level);
			}
		}
		for (ServerLevel level : levels) {
			if (level == null) continue;
			int mobs = 0;
			int monsters = 0;
			for (Entity entity : level.getAllEntities()) {
				if (entity instanceof Mob) mobs++;
				if (entity instanceof Monster) monsters++;
			}
			final int fm = mobs;
			final int fmon = monsters;
			final long time = level.getGameTime();
			source.sendSuccess(() -> Component.literal("§e" + level.dimension().identifier()
					+ " §7mobs=§f" + fm + " §7monsters=§f" + fmon
					+ " §7time=§f" + time + " §7players=§f" + level.players().size()), false);
		}
		return 1;
	}

	private int loadCommand(CommandSourceStack source, String name) {
		try {
			load(name);
			source.sendSuccess(() -> Component.literal("โหลดโลก " + name + " แล้ว"), false);
			return 1;
		} catch (Exception e) {
			source.sendFailure(Component.literal(e.getMessage()));
			return 0;
		}
	}

	private int unloadCommand(CommandSourceStack source, String name) {
		try {
			unload(name);
			source.sendSuccess(() -> Component.literal("ปิดโลก " + name + " แล้ว"), false);
			return 1;
		} catch (Exception e) {
			source.sendFailure(Component.literal(e.getMessage()));
			return 0;
		}
	}

	// ---- utilities ---------------------------------------------------------

	private Path resolveDirectory(MinecraftServer s) {
		Path configured = Path.of(config.worldDirectory);
		return configured.isAbsolute() ? configured : s.getServerDirectory().resolve(configured);
	}

	private <T> T onServer(Callable<T> action) throws Exception {
		MinecraftServer s = server;
		if (s == null) throw new IllegalStateException("เซิร์ฟเวอร์เกมยังไม่พร้อม");
		if (s.isSameThread()) return action.call();
		CompletableFuture<T> future = new CompletableFuture<>();
		s.execute(() -> {
			try {
				future.complete(action.call());
			} catch (Throwable e) {
				future.completeExceptionally(e);
			}
		});
		try {
			return future.get(30, TimeUnit.SECONDS);
		} catch (TimeoutException e) {
			throw new IllegalStateException("เซิร์ฟเวอร์เกมใช้เวลานานเกินไป");
		}
	}
}
