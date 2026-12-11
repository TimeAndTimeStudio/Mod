package studio.timeandtime.claimmap.status;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import studio.timeandtime.claimmap.ClaimMap;
import studio.timeandtime.claimmap.ClaimMapConfig;
import studio.timeandtime.claimmap.RegionManager;
import studio.timeandtime.claimmap.world.WorldLabels;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Runs on the server thread: measures tick time per world, samples JVM/host
 * metrics, and publishes an immutable {@link StatusSnapshot}. The HTTP thread
 * only reads that snapshot (and its pre-rendered JSON), so it never touches the
 * game state.
 */
public final class StatusCollector {
	private static final int TICK_RING = 100;
	private static final int ENTITY_CAP = 20_000;

	private final ClaimMapConfig config;
	private final RegionManager regions;
	private final PlayerActivityTracker activity;
	private final StatusHistoryStore history;
	private final PowerModel powerModel;
	private final EnergyMeter energyMeter;
	private final ThreadMetrics threadMetrics = new ThreadMetrics();
	private final HostMetrics hostMetrics = new HostMetrics();
	private final Map<String, TickStats> tickStats = new HashMap<>();
	private final Map<String, Long> tickStart = new HashMap<>();

	private volatile MinecraftServer server;
	private volatile StatusSnapshot snapshot;
	private volatile String statusJson = "{}";
	private volatile boolean paused;
	private volatile long lastTickMs;
	private ScheduledExecutorService pauseWatch;

	private volatile long startedAtMs;
	private long lastSnapshotMs;
	private long lastHistoryMs;
	private long lastEntitySampleMs;
	private long lastThreadSampleMs;
	private long lastHostSampleMs;
	private long tpsWindowStartMs;
	private int tpsWindowTicks;
	private double measuredTps = 20.0;
	private List<StatusSnapshot.ThreadLoad> threads = List.of();

	public StatusCollector(ClaimMapConfig config, RegionManager regions,
						   PlayerActivityTracker activity, StatusHistoryStore history) {
		this.config = config;
		this.regions = regions;
		this.activity = activity;
		this.history = history;
		this.powerModel = new PowerModel(config);
		this.energyMeter = new EnergyMeter(config.dataDir().resolve("status"), config.statusHistoryDays);
	}

	public void register() {
		ServerTickEvents.START_LEVEL_TICK.register(level -> tickStart.put(key(level), System.nanoTime()));
		ServerTickEvents.END_LEVEL_TICK.register(this::endLevelTick);
		ServerTickEvents.END_SERVER_TICK.register(this::endServerTick);
		startPauseWatch();
	}

	/**
	 * The snapshot is normally rebuilt inside {@link #endServerTick}, which stops
	 * running while the server is paused for being empty (pause-when-empty-seconds).
	 * Without this the dashboard served the boot snapshot forever — uptime stuck
	 * at 0s and old TPS/MSPT/power numbers — which looked like the server hung.
	 * This daemon keeps uptime ticking and flags {@code paused} so the page can
	 * show "Paused · empty" instead of stale figures.
	 */
	private void startPauseWatch() {
		if (pauseWatch != null) return;
		pauseWatch = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "timesmp-status-pause");
			t.setDaemon(true);
			return t;
		});
		pauseWatch.scheduleAtFixedRate(this::refreshWhilePaused, 1, 1, TimeUnit.SECONDS);
	}

	private void refreshWhilePaused() {
		MinecraftServer srv = server;
		StatusSnapshot cur = snapshot;
		if (srv == null || cur == null) return;
		long now = System.currentTimeMillis();
		boolean nowPaused = pausedNow(srv, now);
		if (!nowPaused) {
			// A real tick will rebuild the full snapshot with fresh numbers; all we
			// need to do here is clear the flag so the UI shows "Live" again.
			if (paused) {
				paused = false;
				statusJson = StatusJson.status(rebuild(cur, cur.server().uptimeSec(), false, now));
			}
			return;
		}
		paused = true;
		long uptime = Math.max(cur.server().uptimeSec(), Math.max(0, (now - startedAtMs) / 1000L));
		StatusSnapshot live = rebuild(cur, uptime, true, now);
		snapshot = live;
		statusJson = StatusJson.status(live);
		// Keep the energy meter (and history) ticking while the server is paused
		// for being empty — otherwise kWh/CSV stop growing during downtime.
		energyMeter.update(live.power().watts(), now);
		if (config.statusHistoryEnabled
				&& now - lastHistoryMs >= Math.max(10, config.statusHistorySeconds) * 1000L) {
			lastHistoryMs = now;
			try {
				history.append(live);
			} catch (RuntimeException e) {
				ClaimMap.LOGGER.warn("[status] Could not write history: {}", e.getMessage());
			}
		}
	}

	/**
	 * Vanilla's {@code MinecraftServer.isPaused()} is a base stub that always
	 * returns false on a dedicated server (the empty-pause only skips the tick and
	 * never sets a flag), so detect it from the tick cadence instead: no server
	 * tick for 1.5s while nobody is online. This is also correct when
	 * pause-when-empty-seconds is 0, because then ticks keep coming.
	 */
	private boolean pausedNow(MinecraftServer srv, long now) {
		if (lastTickMs <= 0) return false;
		try {
			return srv.getPlayerList() != null
					&& srv.getPlayerList().getPlayerCount() == 0
					&& now - lastTickMs > 1_500L;
		} catch (RuntimeException e) {
			return false;
		}
	}

	/** Current view-distance, or 0 when the player list is not ready yet. */
	private static int viewDistance(MinecraftServer srv) {
		try {
			return srv.getPlayerList() == null ? 0 : srv.getPlayerList().getViewDistance();
		} catch (RuntimeException e) {
			return 0;
		}
	}

	/** Current simulation-distance, or 0 when the player list is not ready yet. */
	private static int simulationDistance(MinecraftServer srv) {
		try {
			return srv.getPlayerList() == null ? 0 : srv.getPlayerList().getSimulationDistance();
		} catch (RuntimeException e) {
			return 0;
		}
	}

	private static StatusSnapshot rebuild(StatusSnapshot cur, long uptimeSec, boolean paused, long now) {
		StatusSnapshot.ServerInfo old = cur.server();
		StatusSnapshot.ServerInfo info = new StatusSnapshot.ServerInfo(
				uptimeSec, old.tps(), old.mspt(), old.msptP95(), old.playersOnline(),
				old.heapUsedMb(), old.heapCommittedMb(), old.heapMaxMb(), old.nonHeapMb(),
				old.rssMb(), old.cpuPercent(), old.gcCount(), old.gcTimeMs(),
				old.viewDistance(), old.simulationDistance(), paused);
		return new StatusSnapshot(now, info, cur.host(), cur.power(),
				cur.threads(), cur.processes(), cur.worlds(), cur.players());
	}

	public void attach(MinecraftServer server) {
		// Set startedAtMs before publishing `server` (volatile) so the pause-watch
		// thread never computes uptime against a stale 0 after attach.
		this.startedAtMs = System.currentTimeMillis();
		this.server = server;
		this.lastSnapshotMs = 0;
		this.lastHistoryMs = 0;
		this.tpsWindowStartMs = startedAtMs;
		this.tpsWindowTicks = 0;
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			activity.ensure(player);
		}
	}

	public StatusSnapshot snapshot() {
		return snapshot;
	}

	public String statusJson() {
		return statusJson;
	}

	/** Detailed power/energy view for {@code /api/power}. */
	public String powerJson() {
		return StatusJson.power(snapshot, energyMeter);
	}

	/** {@code /api/energy.csv}: daily kWh history for the retention window. */
	public String energyCsv() {
		StatusSnapshot.PowerInfo p = snapshot == null ? null : snapshot.power();
		double price = p == null ? 0 : p.pricePerKwh();
		String currency = p == null ? "" : p.currency();
		return energyMeter.historyCsv(price, currency);
	}

	public void shutdown() {
		energyMeter.flush();
	}

	private void endLevelTick(ServerLevel level) {
		Long start = tickStart.remove(key(level));
		if (start == null) return;
		double ms = (System.nanoTime() - start) / 1_000_000.0;
		stats(key(level)).add(ms);
	}

	private void endServerTick(MinecraftServer srv) {
		if (server == null) {
			server = srv;
			startedAtMs = System.currentTimeMillis();
			tpsWindowStartMs = startedAtMs;
		}
		long now = System.currentTimeMillis();
		lastTickMs = now;
		tpsWindowTicks++;
		if (now - tpsWindowStartMs >= 1_000L) {
			long span = now - tpsWindowStartMs;
			measuredTps = span <= 0 ? 20.0 : Math.min(20.0, tpsWindowTicks * 1000.0 / span);
			tpsWindowStartMs = now;
			tpsWindowTicks = 0;
		}
		if (now - lastSnapshotMs < Math.max(250, config.statusSnapshotMs)) return;
		lastSnapshotMs = now;

		sampleHeavyMetrics(now, srv);
		StatusSnapshot built = build(now, srv);
		snapshot = built;
		statusJson = StatusJson.status(built);
		energyMeter.update(built.power().watts(), now);

		if (config.statusHistoryEnabled
				&& now - lastHistoryMs >= Math.max(10, config.statusHistorySeconds) * 1000L) {
			lastHistoryMs = now;
			try {
				history.append(built);
			} catch (RuntimeException e) {
				ClaimMap.LOGGER.warn("[status] Could not write history: {}", e.getMessage());
			}
		}
	}

	private void sampleHeavyMetrics(long now, MinecraftServer srv) {
		if (now - lastThreadSampleMs >= 5_000L) {
			lastThreadSampleMs = now;
			threads = threadMetrics.sample();
		}
		if (now - lastHostSampleMs >= 5_000L) {
			lastHostSampleMs = now;
			hostMetrics.sample(config.statusHostProcesses);
		}
		if (now - lastEntitySampleMs >= Math.max(1, config.statusEntitySampleSeconds) * 1000L) {
			lastEntitySampleMs = now;
			for (ServerLevel level : srv.getAllLevels()) {
				int count = 0;
				for (Entity ignored : level.getAllEntities()) {
					if (++count >= ENTITY_CAP) break;
				}
				stats(key(level)).entities = count;
			}
		}
	}

	private StatusSnapshot build(long now, MinecraftServer srv) {
		Runtime runtime = Runtime.getRuntime();
		MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
		MemoryUsage nonHeap = ManagementFactory.getMemoryMXBean().getNonHeapMemoryUsage();
		long gcCount = 0;
		long gcTime = 0;
		for (GarbageCollectorMXBean gc : ManagementFactory.getGarbageCollectorMXBeans()) {
			gcCount += Math.max(0, gc.getCollectionCount());
			gcTime += Math.max(0, gc.getCollectionTime());
		}

		List<StatusSnapshot.WorldUsage> worlds = new ArrayList<>();
		int online = 0;
		for (ServerLevel level : srv.getAllLevels()) {
			int players = level.players().size();
			online += players;
			String label = WorldLabels.label(level);
			// Only report the core worlds plus any other world that currently has
			// players. This hides disabled dimensions (nether/end) and dynamic
			// worlds such as "find" as soon as the last player leaves.
			boolean core = "lobby".equals(label) || "main".equals(label);
			if (!core && players == 0) continue;
			TickStats st = stats(key(level));
			worlds.add(new StatusSnapshot.WorldUsage(
					WorldLabels.id(level),
					label,
					players,
					round(st.avg()),
					round(st.p95()),
					level.getChunkSource().getLoadedChunksCount(),
					st.entities));
		}
		worlds.sort(Comparator.comparingInt((StatusSnapshot.WorldUsage w) -> worldRank(w.label()))
				.thenComparing(StatusSnapshot.WorldUsage::label));

		List<StatusSnapshot.PlayerInfo> players = new ArrayList<>();
		for (ServerPlayer player : srv.getPlayerList().getPlayers()) {
			ServerLevel level = player.level();
			BlockPos pos = player.blockPosition();
			StatusSnapshot.AreaInfo area = null;
			if (RegionManager.isClaimableWorld(level)) {
				String cellId = regions.cellIdAt(level, pos.getX(), pos.getZ());
				RegionManager.CellData cell = regions.get(cellId);
				if (cell != null) {
					int members = cell.members == null ? 0 : cell.members.size();
					area = new StatusSnapshot.AreaInfo(cellId, cell.ownerName, members);
				}
			}
			String biome = level.getBiome(pos).unwrapKey()
					.map(key -> key.identifier().toString())
					.orElse("unknown");
			String doing = activity.describe(player);
			players.add(new StatusSnapshot.PlayerInfo(
					player.getScoreboardName(),
					WorldLabels.label(level),
					WorldLabels.id(level),
					area,
					biome,
					round(player.getHealth()),
					player.getFoodData().getFoodLevel(),
					player.getFoodData().getSaturationLevel(),
					player.experienceLevel,
					player.connection.latency(),
					player.gameMode().getName(),
					activity.onlineSeconds(player),
					activity.afkSeconds(player),
					doing,
					activity.lastAction(player),
					activity.recent(player)));
		}
		players.sort(Comparator.comparingInt((StatusSnapshot.PlayerInfo p) -> worldRank(p.world()))
				.thenComparing(StatusSnapshot.PlayerInfo::name));

		StatusSnapshot.ServerInfo info = new StatusSnapshot.ServerInfo(
				Math.max(0, (now - startedAtMs) / 1000L),
				round2(measuredTps),
				round2(srv.getAverageTickTimeNanos() / 1_000_000.0),
				round2(p95TickMs(srv)),
				online,
				heap.getUsed() / MIB,
				heap.getCommitted() / MIB,
				heap.getMax() <= 0 ? runtime.maxMemory() / MIB : heap.getMax() / MIB,
				nonHeap.getUsed() / MIB,
				hostMetrics.rssMb(),
				round2(hostMetrics.processCpuPercent()),
				gcCount,
				gcTime,
				viewDistance(srv),
				simulationDistance(srv),
				pausedNow(srv, now));

		StatusSnapshot.HostInfo host = new StatusSnapshot.HostInfo(
				hostMetrics.cpuModel(),
				hostMetrics.cores(),
				hostMetrics.osName(),
				hostMetrics.javaVersion(),
				round2(hostMetrics.systemCpuPercent()),
				hostMetrics.load1(),
				hostMetrics.load5(),
				hostMetrics.load15(),
				hostMetrics.cpuTempC(),
				hostMetrics.ramUsedMb(),
				hostMetrics.ramTotalMb(),
				hostMetrics.diskUsedGb(),
				hostMetrics.diskTotalGb(),
				hostMetrics.hostUptimeSec());

		StatusSnapshot.PowerInfo power = powerModel.estimate(
				hostMetrics.systemCpuPercent(), info.tps(), info.mspt());

		return new StatusSnapshot(now, info, host, power, threads,
				hostMetrics.processes(), worlds, players);
	}

	private static double p95TickMs(MinecraftServer srv) {
		long[] times = srv.getTickTimesNanos();
		if (times == null || times.length == 0) return 0;
		long[] copy = times.clone();
		java.util.Arrays.sort(copy);
		int index = Math.max(0, Math.min(copy.length - 1, (int) Math.ceil(copy.length * 0.95) - 1));
		return copy[index] / 1_000_000.0;
	}

	private static int worldRank(String label) {
		if ("lobby".equals(label)) return 0;
		if ("main".equals(label)) return 1;
		return 2;
	}

	private static String key(ServerLevel level) {
		return level.dimension().identifier().toString();
	}

	private TickStats stats(String key) {
		return tickStats.computeIfAbsent(key, k -> new TickStats());
	}

	private static double round(double v) {
		return Math.round(v * 10.0) / 10.0;
	}

	private static double round2(double v) {
		return Math.round(v * 100.0) / 100.0;
	}

	private static final long MIB = 1024L * 1024L;

	private static final class TickStats {
		private final double[] values = new double[TICK_RING];
		private int index;
		private int size;
		int entities;

		void add(double ms) {
			values[index] = ms;
			index = (index + 1) % TICK_RING;
			if (size < TICK_RING) size++;
		}

		double avg() {
			if (size == 0) return 0;
			double sum = 0;
			for (int i = 0; i < size; i++) sum += values[i];
			return sum / size;
		}

		double p95() {
			if (size == 0) return 0;
			double[] copy = java.util.Arrays.copyOf(values, size);
			java.util.Arrays.sort(copy);
			int i = Math.max(0, Math.min(size - 1, (int) Math.ceil(size * 0.95) - 1));
			return copy[i];
		}
	}
}