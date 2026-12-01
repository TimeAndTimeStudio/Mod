package studio.timeandtime.claimmap.status;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * One JSONL file per day with a sample every minute. The HTTP thread reads and
 * downsamples it on demand; the server thread appends (one small write/minute).
 */
public final class StatusHistoryStore {
	private static final DateTimeFormatter DATE = DateTimeFormatter.ISO_LOCAL_DATE;
	private static final long HOUR_MS = 3_600_000L;
	private static final long DAY_MS = 86_400_000L;
	private static final int MAX_POINTS = 240;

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
		line.addProperty("tps", snapshot.server().tps());
		line.addProperty("mspt", snapshot.server().mspt());
		line.addProperty("playersOnline", snapshot.server().playersOnline());
		line.addProperty("heapUsedMb", snapshot.server().heapUsedMb());
		line.addProperty("rssMb", snapshot.server().rssMb());
		line.addProperty("cpuPercent", snapshot.server().cpuPercent());
		line.addProperty("powerW", snapshot.power() == null ? 0 : snapshot.power().watts());
		line.addProperty("systemCpuPercent", snapshot.host() == null ? 0 : snapshot.host().systemCpuPercent());
		line.addProperty("cpuTempC", snapshot.host() == null ? 0 : snapshot.host().cpuTempC());
		JsonObject worlds = new JsonObject();
		for (StatusSnapshot.WorldUsage w : snapshot.worlds()) {
			JsonObject o = new JsonObject();
			o.addProperty("players", w.players());
			o.addProperty("mspt", w.mspt());
			o.addProperty("chunks", w.chunks());
			o.addProperty("entities", w.entities());
			worlds.add(w.label(), o);
		}
		line.add("worlds", worlds);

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
	 */
	public String historyCsv(String range, Integer requestedStepSec) {
		long now = System.currentTimeMillis();
		long rangeMs = rangeMs(range);
		int step = requestedStepSec == null ? defaultStep(rangeMs) : clampStep(requestedStepSec);
		List<Sample> samples = read(now - rangeMs);

		long bucketMs = step * 1000L;
		Map<Long, Aggregate> buckets = new TreeMap<>();
		Map<String, Boolean> worldLabels = new LinkedHashMap<>();
		for (Sample s : samples) {
			buckets.computeIfAbsent((s.ts / bucketMs) * bucketMs, k -> new Aggregate()).add(s);
			for (String label : s.worlds.keySet()) worldLabels.put(label, Boolean.TRUE);
		}

		StringBuilder sb = new StringBuilder(4096);
		sb.append("time_iso,unix_ms,tps,mspt_ms,players_online,heap_used_mb,rss_mb,cpu_percent,")
				.append("power_w,system_cpu_percent,cpu_temp_c");
		for (String label : worldLabels.keySet()) {
			sb.append(',').append(header("world_" + label + "_players"));
			sb.append(',').append(header("world_" + label + "_mspt"));
		}
		sb.append("\r\n");

		DateTimeFormatter iso = DateTimeFormatter.ISO_OFFSET_DATE_TIME;
		for (Map.Entry<Long, Aggregate> e : buckets.entrySet()) {
			long ts = e.getKey();
			Aggregate a = e.getValue();
			sb.append(iso.format(Instant.ofEpochMilli(ts).atZone(ZoneId.systemDefault())));
			sb.append(',').append(ts);
			sb.append(',').append(fmt(round2(a.tps / a.count)));
			sb.append(',').append(fmt(round2(a.mspt / a.count)));
			sb.append(',').append(Math.round(a.online / a.count));
			sb.append(',').append(Math.round(a.heap / a.count));
			sb.append(',').append(Math.round(a.rss / a.count));
			sb.append(',').append(fmt(round2(a.cpu / a.count)));
			sb.append(',').append(fmt(round2(a.power / a.count)));
			sb.append(',').append(fmt(round2(a.sysCpu / a.count)));
			sb.append(',').append(fmt(round2(a.temp / a.count)));
			for (String label : worldLabels.keySet()) {
				Double p = a.worldPlayers.get(label);
				Double m = a.worldMspt.get(label);
				sb.append(',').append(p == null ? 0 : Math.round(p / a.worldCount(label)));
				sb.append(',').append(m == null ? "0" : fmt(round2(m / a.worldCount(label))));
			}
			sb.append("\r\n");
		}
		return sb.toString();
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

	private String render(String range, int stepSec, List<Sample> samples) {
		long bucketMs = stepSec * 1000L;
		Map<Long, Aggregate> buckets = new TreeMap<>();
		Map<String, Boolean> worldLabels = new LinkedHashMap<>();
		for (Sample s : samples) {
			long bucket = (s.ts / bucketMs) * bucketMs;
			buckets.computeIfAbsent(bucket, k -> new Aggregate()).add(s);
			for (String label : s.worlds.keySet()) worldLabels.put(label, Boolean.TRUE);
		}

		JsonArray ts = new JsonArray();
		JsonArray tps = new JsonArray();
		JsonArray mspt = new JsonArray();
		JsonArray heap = new JsonArray();
		JsonArray rss = new JsonArray();
		JsonArray cpu = new JsonArray();
		JsonArray online = new JsonArray();
		JsonArray power = new JsonArray();
		JsonArray sysCpu = new JsonArray();
		JsonArray temp = new JsonArray();
		for (Map.Entry<Long, Aggregate> e : buckets.entrySet()) {
			Aggregate a = e.getValue();
			ts.add(e.getKey());
			tps.add(round2(a.tps / a.count));
			mspt.add(round2(a.mspt / a.count));
			heap.add(Math.round(a.heap / a.count));
			rss.add(Math.round(a.rss / a.count));
			cpu.add(round2(a.cpu / a.count));
			online.add(Math.round(a.online / a.count));
			power.add(round2(a.power / a.count));
			sysCpu.add(round2(a.sysCpu / a.count));
			temp.add(round2(a.temp / a.count));
		}

		JsonObject server = new JsonObject();
		server.add("ts", ts);
		server.add("tps", tps);
		server.add("mspt", mspt);
		server.add("heapUsedMb", heap);
		server.add("rssMb", rss);
		server.add("cpuPercent", cpu);
		server.add("playersOnline", online);
		server.add("powerW", power);
		server.add("systemCpuPercent", sysCpu);
		server.add("cpuTempC", temp);

		JsonObject worlds = new JsonObject();
		for (String label : worldLabels.keySet()) {
			JsonArray players = new JsonArray();
			JsonArray msptArr = new JsonArray();
			for (Map.Entry<Long, Aggregate> e : buckets.entrySet()) {
				Aggregate a = e.getValue();
				Double p = a.worldPlayers.get(label);
				Double m = a.worldMspt.get(label);
				players.add(p == null ? 0 : Math.round(p / a.worldCount(label)));
				msptArr.add(m == null ? 0 : round2(m / a.worldCount(label)));
			}
			JsonObject w = new JsonObject();
			w.add("players", players);
			w.add("mspt", msptArr);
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
		out.sort((a, b) -> Long.compare(a.ts, b.ts));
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
			s.tps = number(o, "tps");
			s.mspt = number(o, "mspt");
			s.online = number(o, "playersOnline");
			s.heap = number(o, "heapUsedMb");
			s.rss = number(o, "rssMb");
			s.cpu = number(o, "cpuPercent");
			s.power = number(o, "powerW");
			s.sysCpu = number(o, "systemCpuPercent");
			s.temp = number(o, "cpuTempC");
			if (o.has("worlds") && o.get("worlds").isJsonObject()) {
				for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("worlds").entrySet()) {
					if (!e.getValue().isJsonObject()) continue;
					JsonObject w = e.getValue().getAsJsonObject();
					WorldSample ws = new WorldSample();
					ws.players = number(w, "players");
					ws.mspt = number(w, "mspt");
					s.worlds.put(e.getKey(), ws);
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

	private static long rangeMs(String range) {
		if (range == null) return DAY_MS;
		return switch (range) {
			case "1h" -> HOUR_MS;
			case "6h" -> 6 * HOUR_MS;
			case "7d" -> 7 * DAY_MS;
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
		return Math.max(10, Math.min(s, (int) Math.ceil(7 * 86_400.0 / MAX_POINTS)));
	}

	private static double round2(double v) {
		return Math.round(v * 100.0) / 100.0;
	}

	private static final class Sample {
		long ts;
		double tps;
		double mspt;
		double online;
		double heap;
		double rss;
		double cpu;
		double power;
		double sysCpu;
		double temp;
		final Map<String, WorldSample> worlds = new HashMap<>();
	}

	private static final class WorldSample {
		double players;
		double mspt;
	}

	private static final class Aggregate {
		int count;
		double tps;
		double mspt;
		double online;
		double heap;
		double rss;
		double cpu;
		double power;
		double sysCpu;
		double temp;
		final Map<String, Double> worldPlayers = new HashMap<>();
		final Map<String, Double> worldMspt = new HashMap<>();
		final Map<String, Integer> worldCounts = new HashMap<>();

		void add(Sample s) {
			count++;
			tps += s.tps;
			mspt += s.mspt;
			online += s.online;
			heap += s.heap;
			rss += s.rss;
			cpu += s.cpu;
			power += s.power;
			sysCpu += s.sysCpu;
			temp += s.temp;
			for (Map.Entry<String, WorldSample> e : s.worlds.entrySet()) {
				worldPlayers.merge(e.getKey(), e.getValue().players, Double::sum);
				worldMspt.merge(e.getKey(), e.getValue().mspt, Double::sum);
				worldCounts.merge(e.getKey(), 1, Integer::sum);
			}
		}

		int worldCount(String label) {
			return Math.max(1, worldCounts.getOrDefault(label, 0));
		}
	}
}