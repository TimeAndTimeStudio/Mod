package studio.timeandtime.claimmap.status;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import studio.timeandtime.claimmap.ClaimMap;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * One JSONL file per day with a sample every minute. The HTTP thread reads and
 * downsamples it on demand; the server thread appends (one small write/minute).
 *
 * <p>Each sample stores <b>every</b> metric the dashboard shows: server, host,
 * power, per-world usage and a per-player snapshot (name, world, claim area,
 * biome, health/food/xp/ping, online/AFK seconds, current + last action). The
 * daily files are kept for {@code days} (30 by default) and pruned hourly.
 */
public final class StatusHistoryStore {
	private static final DateTimeFormatter DATE = DateTimeFormatter.ISO_LOCAL_DATE;
	private static final DateTimeFormatter CSV_TIME = DateTimeFormatter
			.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
	private static final DateTimeFormatter ISO_TIME = DateTimeFormatter.ISO_OFFSET_DATE_TIME;
	private static final long HOUR_MS = 3_600_000L;
	private static final long DAY_MS = 86_400_000L;
	/** Target number of points for the longest range (30d at 1h = 720). */
	private static final int MAX_POINTS = 1440;

	private final Path dir;
	private final int days;
	private final int intervalSec;
	private long lastRetentionMs;
	private String cacheKey = "";
	private String cacheJson = "{}";
	private long cacheAt;

	public StatusHistoryStore(Path dir, int days, int intervalSec) {
		this.dir = dir;
		this.days = Math.max(1, days);
		this.intervalSec = Math.max(10, intervalSec);
		try {
			Files.createDirectories(dir);
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[status] Could not create history dir {}: {}", dir, e.getMessage());
		}
		purge();
	}

	public void append(StatusSnapshot snapshot) {
		JsonObject line = new JsonObject();
		line.addProperty("ts", snapshot.ts());

		StatusSnapshot.ServerInfo server = snapshot.server();
		if (server != null) {
			line.addProperty("uptimeSec", server.uptimeSec());
			line.addProperty("tps", server.tps());
			line.addProperty("mspt", server.mspt());
			line.addProperty("msptP95", server.msptP95());
			line.addProperty("viewDistance", server.viewDistance());
			line.addProperty("simulationDistance", server.simulationDistance());
			line.addProperty("playersOnline", server.playersOnline());
			line.addProperty("heapUsedMb", server.heapUsedMb());
			line.addProperty("heapCommittedMb", server.heapCommittedMb());
			line.addProperty("heapMaxMb", server.heapMaxMb());
			line.addProperty("nonHeapMb", server.nonHeapMb());
			line.addProperty("rssMb", server.rssMb());
			line.addProperty("cpuPercent", server.cpuPercent());
			line.addProperty("gcCount", server.gcCount());
			line.addProperty("gcTimeMs", server.gcTimeMs());
		}

		StatusSnapshot.HostInfo host = snapshot.host();
		if (host != null) {
			line.addProperty("systemCpuPercent", host.systemCpuPercent());
			line.addProperty("cpuTempC", host.cpuTempC());
			line.addProperty("load1", host.load1());
			line.addProperty("load5", host.load5());
			line.addProperty("load15", host.load15());
			line.addProperty("ramUsedMb", host.ramUsedMb());
			line.addProperty("ramTotalMb", host.ramTotalMb());
			line.addProperty("diskUsedGb", host.diskUsedGb());
			line.addProperty("diskTotalGb", host.diskTotalGb());
			line.addProperty("hostUptimeSec", host.hostUptimeSec());
		}

		StatusSnapshot.PowerInfo power = snapshot.power();
		if (power != null) {
			line.addProperty("powerW", power.watts());
			line.addProperty("cpuWatts", power.cpuWatts());
			line.addProperty("platformWatts", power.platformWatts());
			line.addProperty("psuEfficiency", power.psuEfficiency());
			line.addProperty("powerLevel", power.level());
		}

		JsonObject worlds = new JsonObject();
		for (StatusSnapshot.WorldUsage w : snapshot.worlds()) {
			JsonObject o = new JsonObject();
			o.addProperty("players", w.players());
			o.addProperty("mspt", w.mspt());
			o.addProperty("msptP95", w.msptP95());
			o.addProperty("chunks", w.chunks());
			o.addProperty("entities", w.entities());
			worlds.add(w.label(), o);
		}
		line.add("worlds", worlds);

		// Top resource consumers only: enough for the dashboard without bloating
		// the daily files (10 threads + 10 processes per minute sample).
		JsonArray threads = new JsonArray();
		List<StatusSnapshot.ThreadLoad> tls = new ArrayList<>(snapshot.threads());
		tls.sort(Comparator.comparingDouble((StatusSnapshot.ThreadLoad t) -> t.cpuPercent()).reversed());
		for (int i = 0; i < Math.min(10, tls.size()); i++) {
			StatusSnapshot.ThreadLoad t = tls.get(i);
			JsonObject o = new JsonObject();
			o.addProperty("group", t.group());
			o.addProperty("cpuPercent", t.cpuPercent());
			o.addProperty("state", t.state());
			threads.add(o);
		}
		line.add("threads", threads);

		JsonArray processes = new JsonArray();
		List<StatusSnapshot.ProcessUsage> pls = new ArrayList<>(snapshot.processes());
		pls.sort(Comparator.comparingDouble((StatusSnapshot.ProcessUsage p) -> p.cpuPercent()).reversed());
		for (int i = 0; i < Math.min(10, pls.size()); i++) {
			StatusSnapshot.ProcessUsage p = pls.get(i);
			JsonObject o = new JsonObject();
			o.addProperty("name", p.name());
			o.addProperty("cpuPercent", p.cpuPercent());
			o.addProperty("rssMb", p.rssMb());
			processes.add(o);
		}
		line.add("processes", processes);

		JsonArray players = new JsonArray();
		for (StatusSnapshot.PlayerInfo p : snapshot.players()) {
			JsonObject o = new JsonObject();
			o.addProperty("name", p.name());
			o.addProperty("world", p.world());
			o.addProperty("worldId", p.worldId());
			StatusSnapshot.AreaInfo area = p.area();
			o.addProperty("area", area == null ? "" : area.id());
			o.addProperty("owner", area == null || area.owner() == null ? "" : area.owner());
			o.addProperty("members", area == null ? 0 : area.members());
			o.addProperty("biome", p.biome());
			o.addProperty("health", p.health());
			o.addProperty("food", p.food());
			o.addProperty("saturation", p.saturation());
			o.addProperty("xp", p.xpLevel());
			o.addProperty("ping", p.pingMs());
			o.addProperty("mode", p.gameMode());
			o.addProperty("online", p.onlineSec());
			o.addProperty("afk", p.afkSec());
			o.addProperty("doing", p.doing());
			StatusSnapshot.ActionInfo last = p.lastAction();
			o.addProperty("lastType", last == null ? "" : last.type());
			o.addProperty("lastDetail", last == null ? "" : last.detail());
			o.addProperty("lastAgo", last == null ? 0 : last.agoSec());
			players.add(o);
		}
		line.add("players", players);

		Path file = dir.resolve("history-" + LocalDate.now().format(DATE) + ".jsonl");
		try {
			Files.writeString(file, line + System.lineSeparator(), StandardCharsets.UTF_8,
					StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[status] Could not append history: {}", e.getMessage());
		}
		long now = System.currentTimeMillis();
		if (now - lastRetentionMs > HOUR_MS) {
			lastRetentionMs = now;
			purge();
		}
	}

	/** JSON for {@code /api/history?range=24h}. */
	public String historyJson(String range, Integer requestedStepSec) {
		long now = System.currentTimeMillis();
		long rangeMs = rangeMs(range);
		int step = requestedStepSec == null ? defaultStep(rangeMs) : clampStep(requestedStepSec);
		String key = range + "|" + step + "|" + (now / 30_000L);
		if (key.equals(cacheKey) && now - cacheAt < 35_000L) return cacheJson;

		List<Sample> samples = read(now - rangeMs);
		String json = render(range, step, samples);
		cacheKey = key;
		cacheJson = json;
		cacheAt = now;
		return json;
	}

	/**
	 * CSV for {@code /api/history.csv?range=24h}. One row per bucket with the
	 * same averaging rules as the JSON view, so the download matches the charts.
	 * Contains every server/host/power metric plus per-world columns.
	 */
	public String historyCsv(String range, Integer requestedStepSec) {
		long now = System.currentTimeMillis();
		long rangeMs = rangeMs(range);
		int step = requestedStepSec == null ? defaultStep(rangeMs) : clampStep(requestedStepSec);
		List<Sample> samples = read(now - rangeMs);

		long bucketMs = step * 1000L;
		TreeMap<Long, Aggregate> buckets = new TreeMap<>();
		Map<String, Boolean> worldLabels = new LinkedHashMap<>();
		for (Sample s : samples) {
			buckets.computeIfAbsent((s.ts / bucketMs) * bucketMs, k -> new Aggregate()).add(s);
			for (String label : s.worlds.keySet()) worldLabels.put(label, Boolean.TRUE);
		}

		StringBuilder sb = new StringBuilder(4096);
		sb.append("time_iso,unix_ms,tps,mspt_ms,mspt_p95_ms,players_online,uptime_sec,")
				.append("heap_used_mb,heap_committed_mb,heap_max_mb,nonheap_mb,rss_mb,cpu_percent,")
				.append("gc_count,gc_time_ms,power_w,cpu_watts,platform_watts,psu_efficiency,power_level,")
				.append("system_cpu_percent,cpu_temp_c,load1,load5,load15,")
				.append("ram_used_mb,ram_total_mb,disk_used_gb,disk_total_gb,host_uptime_sec");
		for (String label : worldLabels.keySet()) {
			sb.append(',').append(header("world_" + label + "_players"));
			sb.append(',').append(header("world_" + label + "_mspt"));
			sb.append(',').append(header("world_" + label + "_mspt_p95"));
			sb.append(',').append(header("world_" + label + "_chunks"));
			sb.append(',').append(header("world_" + label + "_entities"));
		}
		sb.append("\r\n");

		for (long ts : fullBuckets(buckets, bucketMs)) {
			Aggregate a = buckets.get(ts);
			sb.append(ISO_TIME.format(Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault())));
			sb.append(',').append(ts);
			if (a == null) {
				// Server off / paused for this bucket: write a blank row so the
				// CSV matches the chart's broken line.
				for (int i = 0; i < 28 + worldLabels.size() * 5; i++) sb.append(',');
				sb.append("\r\n");
				continue;
			}
			sb.append(',').append(fmt(round2(a.tps / a.count)));
			sb.append(',').append(fmt(round2(a.mspt / a.count)));
			sb.append(',').append(fmt(round2(a.msptP95 / a.count)));
			sb.append(',').append(Math.round(a.online / a.count));
			sb.append(',').append(Math.round(a.uptime / a.count));
			sb.append(',').append(Math.round(a.heap / a.count));
			sb.append(',').append(Math.round(a.heapCommitted / a.count));
			sb.append(',').append(Math.round(a.heapMax / a.count));
			sb.append(',').append(Math.round(a.nonHeap / a.count));
			sb.append(',').append(Math.round(a.rss / a.count));
			sb.append(',').append(fmt(round2(a.cpu / a.count)));
			sb.append(',').append(Math.round(a.gcCount / a.count));
			sb.append(',').append(Math.round(a.gcTimeMs / a.count));
			sb.append(',').append(fmt(round2(a.power / a.count)));
			sb.append(',').append(fmt(round2(a.cpuWatts / a.count)));
			sb.append(',').append(fmt(round2(a.platformWatts / a.count)));
			sb.append(',').append(fmt(round2(a.psuEfficiency / a.count)));
			sb.append(',').append(csv(a.powerLevel));
			sb.append(',').append(fmt(round2(a.sysCpu / a.count)));
			sb.append(',').append(fmt(round2(a.temp / a.count)));
			sb.append(',').append(fmt(round2(a.load1 / a.count)));
			sb.append(',').append(fmt(round2(a.load5 / a.count)));
			sb.append(',').append(fmt(round2(a.load15 / a.count)));
			sb.append(',').append(Math.round(a.ramUsed / a.count));
			sb.append(',').append(Math.round(a.ramTotal / a.count));
			sb.append(',').append(fmt(round2(a.diskUsed / a.count)));
			sb.append(',').append(fmt(round2(a.diskTotal / a.count)));
			sb.append(',').append(Math.round(a.hostUptime / a.count));
			for (String label : worldLabels.keySet()) {
				Double p = a.worldPlayers.get(label);
				Double m = a.worldMspt.get(label);
				Double p95 = a.worldMsptP95.get(label);
				Double chunks = a.worldChunks.get(label);
				Double entities = a.worldEntities.get(label);
				sb.append(',').append(p == null ? 0 : Math.round(p / a.worldCount(label)));
				sb.append(',').append(m == null ? "0" : fmt(round2(m / a.worldCount(label))));
				sb.append(',').append(p95 == null ? "0" : fmt(round2(p95 / a.worldCount(label))));
				sb.append(',').append(chunks == null ? 0 : Math.round(chunks / a.worldCount(label)));
				sb.append(',').append(entities == null ? 0 : Math.round(entities / a.worldCount(label)));
			}
			sb.append("\r\n");
		}
		return sb.toString();
	}

	/**
	 * JSON for {@code /api/distance?range=30d}: view-distance and
	 * simulation-distance as the dynamic manager moved them, averaged per bucket.
	 * A bucket with no sample (server off, or a time before the metric was
	 * recorded) emits null so the chart breaks the line instead of bridging it.
	 */
	public String distanceJson(String range, Integer requestedStepSec) {
		long now = System.currentTimeMillis();
		long rangeMs = rangeMs(range);
		int step = requestedStepSec == null ? defaultStep(rangeMs) : clampStep(requestedStepSec);
		List<Sample> samples = read(now - rangeMs);

		long bucketMs = step * 1000L;
		TreeMap<Long, Aggregate> buckets = new TreeMap<>();
		for (Sample s : samples) {
			buckets.computeIfAbsent((s.ts / bucketMs) * bucketMs, k -> new Aggregate()).add(s);
		}

		JsonArray ts = new JsonArray();
		JsonArray view = new JsonArray();
		JsonArray sim = new JsonArray();
		for (long key : fullBuckets(buckets, bucketMs)) {
			ts.add(key);
			Aggregate a = buckets.get(key);
			if (a == null || a.distKnown == 0) {
				view.add(JsonNull.INSTANCE);
				sim.add(JsonNull.INSTANCE);
				continue;
			}
			view.add(round2(a.viewDistance / a.distKnown));
			sim.add(round2(a.simulationDistance / a.distKnown));
		}

		JsonObject root = new JsonObject();
		root.addProperty("range", range);
		root.addProperty("stepSec", step);
		root.add("t", ts);
		root.add("viewDistance", view);
		root.add("simulationDistance", sim);
		return root.toString();
	}

	/**
	 * CSV for {@code /api/distance.csv?range=30d}: the same buckets the chart
	 * draws. An empty bucket (server off, or the metric not recorded yet) is a
	 * blank row, matching the broken line on the chart.
	 */
	public String distanceCsv(String range, Integer requestedStepSec) {
		long now = System.currentTimeMillis();
		long rangeMs = rangeMs(range);
		int step = requestedStepSec == null ? defaultStep(rangeMs) : clampStep(requestedStepSec);
		List<Sample> samples = read(now - rangeMs);

		long bucketMs = step * 1000L;
		TreeMap<Long, Aggregate> buckets = new TreeMap<>();
		for (Sample s : samples) {
			buckets.computeIfAbsent((s.ts / bucketMs) * bucketMs, k -> new Aggregate()).add(s);
		}

		StringBuilder sb = new StringBuilder(1024);
		sb.append("time_iso,unix_ms,view_distance,simulation_distance\r\n");
		for (long ts : fullBuckets(buckets, bucketMs)) {
			sb.append(ISO_TIME.format(Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault())));
			sb.append(',').append(ts);
			Aggregate a = buckets.get(ts);
			if (a == null || a.distKnown == 0) {
				sb.append(",,\r\n");
				continue;
			}
			sb.append(',').append(fmt(round2(a.viewDistance / a.distKnown)));
			sb.append(',').append(fmt(round2(a.simulationDistance / a.distKnown)));
			sb.append("\r\n");
		}
		return sb.toString();
	}

	/**
	 * CSV for {@code /api/players-history.csv?range=30d}: one row per player per
	 * time bucket (the latest state seen in that bucket). Includes players that
	 * were only online for part of the bucket.
	 */
	public String playersCsv(String range, Integer requestedStepSec) {
		long now = System.currentTimeMillis();
		long rangeMs = rangeMs(range);
		int step = requestedStepSec == null ? defaultStep(rangeMs) : clampStep(requestedStepSec);
		List<Sample> samples = read(now - rangeMs);

		long bucketMs = step * 1000L;
		Map<Long, Map<String, PlayerSample>> buckets = new TreeMap<>();
		for (Sample s : samples) {
			Map<String, PlayerSample> bucket = buckets.computeIfAbsent(
					(s.ts / bucketMs) * bucketMs, k -> new LinkedHashMap<>());
			// Latest state per player wins within a bucket.
			for (PlayerSample p : s.players) bucket.put(p.name, p);
		}

		StringBuilder sb = new StringBuilder(4096);
		sb.append("time_iso,unix_ms,player,world,world_id,area,claim_owner,claim_members,biome,")
				.append("health,food,saturation,xp_level,ping_ms,game_mode,online_sec,afk_sec,doing,")
				.append("last_action_type,last_action_detail,last_action_ago_sec\r\n");

		for (Map.Entry<Long, Map<String, PlayerSample>> e : buckets.entrySet()) {
			long ts = e.getKey();
			String iso = ISO_TIME.format(Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()));
			List<PlayerSample> rows = new ArrayList<>(e.getValue().values());
			rows.sort(Comparator.comparing(p -> p.name));
			for (PlayerSample p : rows) {
				sb.append(iso).append(',')
						.append(ts).append(',')
						.append(csv(p.name)).append(',')
						.append(csv(p.world)).append(',')
						.append(csv(p.worldId)).append(',')
						.append(csv(p.area)).append(',')
						.append(csv(p.owner)).append(',')
						.append(p.members).append(',')
						.append(csv(p.biome)).append(',')
						.append(fmt(p.health)).append(',')
						.append(p.food).append(',')
						.append(fmt(round2(p.saturation))).append(',')
						.append(p.xp).append(',')
						.append(p.ping).append(',')
						.append(csv(p.mode)).append(',')
						.append(p.onlineSec).append(',')
						.append(p.afkSec).append(',')
						.append(csv(p.doing)).append(',')
						.append(csv(p.lastType)).append(',')
						.append(csv(p.lastDetail)).append(',')
						.append(p.lastAgo).append("\r\n");
			}
		}
		return sb.toString();
	}

	/**
	 * CSV for {@code /api/resources-history.csv?range=30d}: one row per time
	 * bucket per thread group / host process (avg + peak CPU, latest state,
	 * average RSS). Older samples simply have no rows, so the file spans the
	 * whole retention window.
	 */
	public String resourcesCsv(String range, Integer requestedStepSec) {
		long now = System.currentTimeMillis();
		long rangeMs = rangeMs(range);
		int step = requestedStepSec == null ? defaultStep(rangeMs) : clampStep(requestedStepSec);
		List<Sample> samples = read(now - rangeMs);

		long bucketMs = step * 1000L;
		// bucket -> name -> accumulator
		Map<Long, Map<String, ResAcc>> buckets = new TreeMap<>();
		for (Sample s : samples) {
			Map<String, ResAcc> bucket = buckets.computeIfAbsent(
					(s.ts / bucketMs) * bucketMs, k -> new LinkedHashMap<>());
			for (ThreadSample t : s.threads) {
				ResAcc a = bucket.computeIfAbsent("thread\u0000" + t.group(), k -> new ResAcc());
				a.add(t.cpu());
				a.state = t.state();
			}
			for (ProcSample p : s.processes) {
				ResAcc a = bucket.computeIfAbsent("process\u0000" + p.name(), k -> new ResAcc());
				a.add(p.cpu());
				a.rssSum += p.rssMb();
				a.rssN++;
			}
		}

		StringBuilder sb = new StringBuilder(4096);
		sb.append("time_iso,unix_ms,type,name,cpu_percent_avg,cpu_percent_max,state,rss_mb_avg\r\n");
		for (Map.Entry<Long, Map<String, ResAcc>> e : buckets.entrySet()) {
			long ts = e.getKey();
			String iso = ISO_TIME.format(Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault()));
			List<Map.Entry<String, ResAcc>> rows = new ArrayList<>(e.getValue().entrySet());
			rows.sort(Map.Entry.comparingByKey());
			for (Map.Entry<String, ResAcc> row : rows) {
				String key = row.getKey();
				ResAcc a = row.getValue();
				int sep = key.indexOf('\u0000');
				String type = key.substring(0, sep);
				String name = key.substring(sep + 1);
				sb.append(iso).append(',')
						.append(ts).append(',')
						.append(type).append(',')
						.append(csv(name)).append(',')
						.append(fmt(a.sum / a.n)).append(',')
						.append(fmt(a.max)).append(',')
						.append(csv(a.state)).append(',')
						.append(a.rssN > 0 ? fmt(a.rssSum / a.rssN) : "").append("\r\n");
			}
		}
		return sb.toString();
	}

	/** Running average / peak / latest state for one resource name in a bucket. */
	private static final class ResAcc {
		double sum;
		int n;
		double max;
		double rssSum;
		int rssN;
		String state = "";

		void add(double cpu) {
			sum += cpu;
			n++;
			if (cpu > max) max = cpu;
		}
	}

	private static String header(String raw) {
		StringBuilder b = new StringBuilder(raw.length());
		for (int i = 0; i < raw.length(); i++) {
			char c = raw.charAt(i);
			boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
					|| (c >= '0' && c <= '9') || c == '_';
			b.append(ok ? c : '_');
		}
		return b.toString().toLowerCase(Locale.ROOT);
	}

	private static String fmt(double v) {
		return Double.toString(v);
	}

	private static String csv(String value) {
		if (value == null || value.isEmpty()) return "";
		boolean needs = false;
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			if (c == ',' || c == '"' || c == '\n' || c == '\r') {
				needs = true;
				break;
			}
		}
		if (!needs) return value;
		return '"' + value.replace("\"", "\"\"") + '"';
	}

	/**
	 * Every bucket timestamp from the first to the last present, stepping by
	 * {@code bucketMs}. Buckets the server skipped (off / paused) are included so
	 * callers can emit an explicit gap ({@code null} series value, blank CSV row).
	 */
	private static List<Long> fullBuckets(TreeMap<Long, ?> buckets, long bucketMs) {
		List<Long> out = new ArrayList<>();
		if (buckets.isEmpty()) return out;
		long last = buckets.lastKey();
		for (long t = buckets.firstKey(); t <= last; t += bucketMs) {
			out.add(t);
		}
		return out;
	}

	private String render(String range, int stepSec, List<Sample> samples) {
		long bucketMs = stepSec * 1000L;
		TreeMap<Long, Aggregate> buckets = new TreeMap<>();
		Map<String, Boolean> worldLabels = new LinkedHashMap<>();
		for (Sample s : samples) {
			long bucket = (s.ts / bucketMs) * bucketMs;
			buckets.computeIfAbsent(bucket, k -> new Aggregate()).add(s);
			for (String label : s.worlds.keySet()) worldLabels.put(label, Boolean.TRUE);
		}

		JsonArray ts = new JsonArray();
		JsonArray tps = new JsonArray();
		JsonArray mspt = new JsonArray();
		JsonArray msptP95 = new JsonArray();
		JsonArray heap = new JsonArray();
		JsonArray heapCommitted = new JsonArray();
		JsonArray heapMax = new JsonArray();
		JsonArray nonHeap = new JsonArray();
		JsonArray rss = new JsonArray();
		JsonArray cpu = new JsonArray();
		JsonArray gcCount = new JsonArray();
		JsonArray gcTimeMs = new JsonArray();
		JsonArray online = new JsonArray();
		JsonArray uptime = new JsonArray();
		JsonArray power = new JsonArray();
		JsonArray cpuWatts = new JsonArray();
		JsonArray platformWatts = new JsonArray();
		JsonArray sysCpu = new JsonArray();
		JsonArray temp = new JsonArray();
		JsonArray load1 = new JsonArray();
		JsonArray load5 = new JsonArray();
		JsonArray load15 = new JsonArray();
		JsonArray ramUsed = new JsonArray();
		JsonArray ramTotal = new JsonArray();
		JsonArray diskUsed = new JsonArray();
		JsonArray diskTotal = new JsonArray();
		for (long key : fullBuckets(buckets, bucketMs)) {
			ts.add(key);
			Aggregate a = buckets.get(key);
			if (a == null) {
				// Server off / paused during this bucket: emit nulls so the web
				// chart breaks the line instead of bridging the gap.
				for (JsonArray arr : new JsonArray[] { tps, mspt, msptP95, heap, heapCommitted,
						heapMax, nonHeap, rss, cpu, gcCount, gcTimeMs, online, uptime, power,
						cpuWatts, platformWatts, sysCpu, temp, load1, load5, load15, ramUsed,
						ramTotal, diskUsed, diskTotal }) {
					arr.add(JsonNull.INSTANCE);
				}
				continue;
			}
			tps.add(round2(a.tps / a.count));
			mspt.add(round2(a.mspt / a.count));
			msptP95.add(round2(a.msptP95 / a.count));
			heap.add(Math.round(a.heap / a.count));
			heapCommitted.add(Math.round(a.heapCommitted / a.count));
			heapMax.add(Math.round(a.heapMax / a.count));
			nonHeap.add(Math.round(a.nonHeap / a.count));
			rss.add(Math.round(a.rss / a.count));
			cpu.add(round2(a.cpu / a.count));
			gcCount.add(Math.round(a.gcCount / a.count));
			gcTimeMs.add(Math.round(a.gcTimeMs / a.count));
			online.add(Math.round(a.online / a.count));
			uptime.add(Math.round(a.uptime / a.count));
			power.add(round2(a.power / a.count));
			cpuWatts.add(round2(a.cpuWatts / a.count));
			platformWatts.add(round2(a.platformWatts / a.count));
			sysCpu.add(round2(a.sysCpu / a.count));
			temp.add(round2(a.temp / a.count));
			load1.add(round2(a.load1 / a.count));
			load5.add(round2(a.load5 / a.count));
			load15.add(round2(a.load15 / a.count));
			ramUsed.add(Math.round(a.ramUsed / a.count));
			ramTotal.add(Math.round(a.ramTotal / a.count));
			diskUsed.add(round2(a.diskUsed / a.count));
			diskTotal.add(round2(a.diskTotal / a.count));
		}

		JsonObject server = new JsonObject();
		server.add("ts", ts);
		server.add("tps", tps);
		server.add("mspt", mspt);
		server.add("msptP95", msptP95);
		server.add("heapUsedMb", heap);
		server.add("heapCommittedMb", heapCommitted);
		server.add("heapMaxMb", heapMax);
		server.add("nonHeapMb", nonHeap);
		server.add("rssMb", rss);
		server.add("cpuPercent", cpu);
		server.add("gcCount", gcCount);
		server.add("gcTimeMs", gcTimeMs);
		server.add("playersOnline", online);
		server.add("uptimeSec", uptime);
		server.add("powerW", power);
		server.add("cpuWatts", cpuWatts);
		server.add("platformWatts", platformWatts);
		server.add("systemCpuPercent", sysCpu);
		server.add("cpuTempC", temp);
		server.add("load1", load1);
		server.add("load5", load5);
		server.add("load15", load15);
		server.add("ramUsedMb", ramUsed);
		server.add("ramTotalMb", ramTotal);
		server.add("diskUsedGb", diskUsed);
		server.add("diskTotalGb", diskTotal);

		JsonObject worlds = new JsonObject();
		for (String label : worldLabels.keySet()) {
			JsonArray players = new JsonArray();
			JsonArray msptArr = new JsonArray();
			JsonArray p95Arr = new JsonArray();
			JsonArray chunksArr = new JsonArray();
			JsonArray entitiesArr = new JsonArray();
			for (long key : fullBuckets(buckets, bucketMs)) {
				Aggregate a = buckets.get(key);
				if (a == null) {
					players.add(JsonNull.INSTANCE);
					msptArr.add(JsonNull.INSTANCE);
					p95Arr.add(JsonNull.INSTANCE);
					chunksArr.add(JsonNull.INSTANCE);
					entitiesArr.add(JsonNull.INSTANCE);
					continue;
				}
				Double p = a.worldPlayers.get(label);
				Double m = a.worldMspt.get(label);
				Double p95 = a.worldMsptP95.get(label);
				Double chunks = a.worldChunks.get(label);
				Double entities = a.worldEntities.get(label);
				players.add(p == null ? 0 : Math.round(p / a.worldCount(label)));
				msptArr.add(m == null ? 0 : round2(m / a.worldCount(label)));
				p95Arr.add(p95 == null ? 0 : round2(p95 / a.worldCount(label)));
				chunksArr.add(chunks == null ? 0 : Math.round(chunks / a.worldCount(label)));
				entitiesArr.add(entities == null ? 0 : Math.round(entities / a.worldCount(label)));
			}
			JsonObject w = new JsonObject();
			w.add("players", players);
			w.add("mspt", msptArr);
			w.add("msptP95", p95Arr);
			w.add("chunks", chunksArr);
			w.add("entities", entitiesArr);
			worlds.add(label, w);
		}

		JsonObject root = new JsonObject();
		root.addProperty("range", range);
		root.addProperty("stepSec", stepSec);
		root.add("server", server);
		root.add("worlds", worlds);
		return root.toString();
	}

	private List<Sample> read(long from) {
		List<Sample> out = new ArrayList<>();
		LocalDate start = Instant.ofEpochMilli(from).atZone(ZoneId.systemDefault()).toLocalDate();
		LocalDate today = LocalDate.now();
		LocalDate date = start;
		while (!date.isAfter(today)) {
			Path file = dir.resolve("history-" + date.format(DATE) + ".jsonl");
			date = date.plusDays(1);
			if (!Files.isRegularFile(file)) continue;
			try {
				for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
					Sample s = parse(line);
					if (s != null && s.ts >= from) out.add(s);
				}
			} catch (IOException e) {
				ClaimMap.LOGGER.warn("[status] Could not read history {}: {}", file.getFileName(), e.getMessage());
			}
		}
		out.sort(Comparator.comparingLong(a -> a.ts));
		return out;
	}

	private static Sample parse(String line) {
		if (line == null || line.isBlank()) return null;
		try {
			JsonElement el = JsonParser.parseString(line);
			if (!el.isJsonObject()) return null;
			JsonObject o = el.getAsJsonObject();
			if (!o.has("ts")) return null;
			Sample s = new Sample();
			s.ts = o.get("ts").getAsLong();
			s.uptime = number(o, "uptimeSec");
			s.tps = number(o, "tps");
			s.mspt = number(o, "mspt");
			s.msptP95 = number(o, "msptP95");
			// Absent before the dynamic-distance chart existed: keep it unknown
			// (NaN) so the series shows a gap instead of a misleading zero.
			s.viewDistance = o.has("viewDistance") ? number(o, "viewDistance") : Double.NaN;
			s.simulationDistance = o.has("simulationDistance") ? number(o, "simulationDistance") : Double.NaN;
			s.online = number(o, "playersOnline");
			s.heap = number(o, "heapUsedMb");
			s.heapCommitted = number(o, "heapCommittedMb");
			s.heapMax = number(o, "heapMaxMb");
			s.nonHeap = number(o, "nonHeapMb");
			s.rss = number(o, "rssMb");
			s.cpu = number(o, "cpuPercent");
			s.gcCount = number(o, "gcCount");
			s.gcTimeMs = number(o, "gcTimeMs");
			s.power = number(o, "powerW");
			s.cpuWatts = number(o, "cpuWatts");
			s.platformWatts = number(o, "platformWatts");
			s.psuEfficiency = number(o, "psuEfficiency");
			s.powerLevel = string(o, "powerLevel");
			s.sysCpu = number(o, "systemCpuPercent");
			s.temp = number(o, "cpuTempC");
			s.load1 = number(o, "load1");
			s.load5 = number(o, "load5");
			s.load15 = number(o, "load15");
			s.ramUsed = number(o, "ramUsedMb");
			s.ramTotal = number(o, "ramTotalMb");
			s.diskUsed = number(o, "diskUsedGb");
			s.diskTotal = number(o, "diskTotalGb");
			s.hostUptime = number(o, "hostUptimeSec");
			if (o.has("worlds") && o.get("worlds").isJsonObject()) {
				for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("worlds").entrySet()) {
					if (!e.getValue().isJsonObject()) continue;
					JsonObject w = e.getValue().getAsJsonObject();
					WorldSample ws = new WorldSample();
					ws.players = number(w, "players");
					ws.mspt = number(w, "mspt");
					ws.msptP95 = number(w, "msptP95");
					ws.chunks = number(w, "chunks");
					ws.entities = number(w, "entities");
					s.worlds.put(e.getKey(), ws);
				}
			}
			if (o.has("players") && o.get("players").isJsonArray()) {
				for (JsonElement pe : o.getAsJsonArray("players")) {
					if (!pe.isJsonObject()) continue;
					JsonObject p = pe.getAsJsonObject();
					s.players.add(new PlayerSample(
							string(p, "name"), string(p, "world"), string(p, "worldId"),
							string(p, "area"), string(p, "owner"), (int) number(p, "members"),
							string(p, "biome"), number(p, "health"), (int) number(p, "food"),
							number(p, "saturation"), (int) number(p, "xp"), (int) number(p, "ping"),
							string(p, "mode"), (long) number(p, "online"), (long) number(p, "afk"),
							string(p, "doing"), string(p, "lastType"), string(p, "lastDetail"),
							(long) number(p, "lastAgo")));
				}
			}
			if (o.has("threads") && o.get("threads").isJsonArray()) {
				for (JsonElement te : o.getAsJsonArray("threads")) {
					if (!te.isJsonObject()) continue;
					JsonObject t = te.getAsJsonObject();
					s.threads.add(new ThreadSample(string(t, "group"), number(t, "cpuPercent"),
							string(t, "state")));
				}
			}
			if (o.has("processes") && o.get("processes").isJsonArray()) {
				for (JsonElement pe : o.getAsJsonArray("processes")) {
					if (!pe.isJsonObject()) continue;
					JsonObject p = pe.getAsJsonObject();
					s.processes.add(new ProcSample(string(p, "name"), number(p, "cpuPercent"),
							number(p, "rssMb")));
				}
			}
			return s;
		} catch (RuntimeException e) {
			return null;
		}
	}

	private static double number(JsonObject o, String key) {
		if (!o.has(key) || o.get(key).isJsonNull()) return 0;
		try {
			return o.get(key).getAsDouble();
		} catch (RuntimeException e) {
			return 0;
		}
	}

	private static String string(JsonObject o, String key) {
		if (!o.has(key) || o.get(key).isJsonNull()) return "";
		try {
			return o.get(key).getAsString();
		} catch (RuntimeException e) {
			return "";
		}
	}

	private void purge() {
		LocalDate cutoff = LocalDate.now().minusDays(days);
		try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "history-*.jsonl")) {
			for (Path file : files) {
				String name = file.getFileName().toString();
				String datePart = name.substring("history-".length(), name.length() - ".jsonl".length());
				try {
					LocalDate date = LocalDate.parse(datePart, DATE);
					if (date.isBefore(cutoff)) Files.deleteIfExists(file);
				} catch (DateTimeParseException | IOException ignored) {
				}
			}
		} catch (IOException ignored) {
		}
	}

	/** Window for a range key; {@code 30d}/{@code all} follow the configured retention. */
	private long rangeMs(String range) {
		long retention = Math.max(1, days) * DAY_MS;
		if (range == null) return DAY_MS;
		return switch (range) {
			case "1h" -> HOUR_MS;
			case "6h" -> 6 * HOUR_MS;
			case "7d" -> Math.min(7 * DAY_MS, retention);
			case "30d", "all" -> retention;
			case "24h" -> DAY_MS;
			default -> DAY_MS;
		};
	}

	private static int defaultStep(long rangeMs) {
		if (rangeMs <= HOUR_MS) return 30;
		if (rangeMs <= 6 * HOUR_MS) return 180;
		if (rangeMs <= DAY_MS) return 600;
		return 3_600;
	}

	private static int clampStep(int step) {
		int s = Math.max(10, Math.min(86_400, step));
		return Math.max(10, Math.min(s, (int) Math.ceil(30 * 86_400.0 / MAX_POINTS)));
	}

	private static double round2(double v) {
		return Math.round(v * 100.0) / 100.0;
	}

	private static final class Sample {
		long ts;
		double uptime;
		double tps;
		double mspt;
		double msptP95;
		double viewDistance;
		double simulationDistance;
		double online;
		double heap;
		double heapCommitted;
		double heapMax;
		double nonHeap;
		double rss;
		double cpu;
		double gcCount;
		double gcTimeMs;
		double power;
		double cpuWatts;
		double platformWatts;
		double psuEfficiency;
		String powerLevel = "";
		double sysCpu;
		double temp;
		double load1;
		double load5;
		double load15;
		double ramUsed;
		double ramTotal;
		double diskUsed;
		double diskTotal;
		double hostUptime;
		final Map<String, WorldSample> worlds = new HashMap<>();
		final List<PlayerSample> players = new ArrayList<>();
		final List<ThreadSample> threads = new ArrayList<>();
		final List<ProcSample> processes = new ArrayList<>();
	}

	private record ThreadSample(String group, double cpu, String state) {
	}

	private record ProcSample(String name, double cpu, double rssMb) {
	}

	private static final class WorldSample {
		double players;
		double mspt;
		double msptP95;
		double chunks;
		double entities;
	}

	private record PlayerSample(
			String name, String world, String worldId, String area, String owner, int members,
			String biome, double health, int food, double saturation, int xp, int ping,
			String mode, long onlineSec, long afkSec, String doing,
			String lastType, String lastDetail, long lastAgo) {
	}

	private static final class Aggregate {
		int count;
		double uptime;
		double tps;
		double mspt;
		double msptP95;
		double viewDistance;
		double simulationDistance;
		int distKnown;
		double online;
		double heap;
		double heapCommitted;
		double heapMax;
		double nonHeap;
		double rss;
		double cpu;
		double gcCount;
		double gcTimeMs;
		double power;
		double cpuWatts;
		double platformWatts;
		double psuEfficiency;
		double sysCpu;
		double temp;
		double load1;
		double load5;
		double load15;
		double ramUsed;
		double ramTotal;
		double diskUsed;
		double diskTotal;
		double hostUptime;
		String powerLevel = "";
		final Map<String, Double> worldPlayers = new HashMap<>();
		final Map<String, Double> worldMspt = new HashMap<>();
		final Map<String, Double> worldMsptP95 = new HashMap<>();
		final Map<String, Double> worldChunks = new HashMap<>();
		final Map<String, Double> worldEntities = new HashMap<>();
		final Map<String, Integer> worldCounts = new HashMap<>();

		void add(Sample s) {
			count++;
			uptime += s.uptime;
			tps += s.tps;
			mspt += s.mspt;
			msptP95 += s.msptP95;
			if (!Double.isNaN(s.viewDistance)) {
				viewDistance += s.viewDistance;
				simulationDistance += s.simulationDistance;
				distKnown++;
			}
			online += s.online;
			heap += s.heap;
			heapCommitted += s.heapCommitted;
			heapMax += s.heapMax;
			nonHeap += s.nonHeap;
			rss += s.rss;
			cpu += s.cpu;
			gcCount += s.gcCount;
			gcTimeMs += s.gcTimeMs;
			power += s.power;
			cpuWatts += s.cpuWatts;
			platformWatts += s.platformWatts;
			psuEfficiency += s.psuEfficiency;
			if (powerLevel.isEmpty()) powerLevel = s.powerLevel;
			sysCpu += s.sysCpu;
			temp += s.temp;
			load1 += s.load1;
			load5 += s.load5;
			load15 += s.load15;
			ramUsed += s.ramUsed;
			ramTotal += s.ramTotal;
			diskUsed += s.diskUsed;
			diskTotal += s.diskTotal;
			hostUptime += s.hostUptime;
			for (Map.Entry<String, WorldSample> e : s.worlds.entrySet()) {
				WorldSample ws = e.getValue();
				worldPlayers.merge(e.getKey(), ws.players, Double::sum);
				worldMspt.merge(e.getKey(), ws.mspt, Double::sum);
				worldMsptP95.merge(e.getKey(), ws.msptP95, Double::sum);
				worldChunks.merge(e.getKey(), ws.chunks, Double::sum);
				worldEntities.merge(e.getKey(), ws.entities, Double::sum);
				worldCounts.merge(e.getKey(), 1, Integer::sum);
			}
		}

		int worldCount(String label) {
			return Math.max(1, worldCounts.getOrDefault(label, 0));
		}
	}
}