package studio.timeandtime.claimmap.status;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import studio.timeandtime.claimmap.ClaimMap;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * Accumulates estimated energy use while the server is running and persists the
 * running totals to {@code config/timesmp/status/energy.json}. Downtime between
 * runs is not counted (the machine may still be on, but the server is not).
 *
 * <p>Every completed day is appended to {@code energy-history.jsonl} so the
 * dashboard can chart and export up to {@code statusHistoryDays} days of kWh.
 */
public final class EnergyMeter {
	private static final long MAX_GAP_MS = 300_000L;
	private static final long FLUSH_MS = 60_000L;
	/** The external sampler is "alive" while it has written within this window. */
	private static final long EXTERNAL_STALE_MS = 120_000L;
	private static final double MS_PER_KWH = 3_600_000_000.0;

	private final Path file;
	private final Path historyFile;
	/** Files written by the out-of-process sampler ({@code timesmp-meter}); see {@link #externalActive()}. */
	private final Path hostFile;
	private final Path hostHistoryFile;
	private final int historyDays;
	private long externalCheckedMs;
	private boolean externalActiveCache;
	/** One row per completed day, oldest first; capped at {@link #historyDays}. */
	private final List<Row> history = new ArrayList<>();
	private LocalDate day;
	private YearMonth month;
	private double dayKwh;
	private double monthKwh;
	private long lastUpdateMs;
	private long lastFlushMs;
	private long startMs;

	/** One completed day of metering. */
	public record Row(String day, double kwh) {
	}

	public EnergyMeter(Path dir, int historyDays) {
		this.file = dir.resolve("energy.json");
		this.historyFile = dir.resolve("energy-history.jsonl");
		this.hostFile = dir.resolve("host-energy.json");
		this.hostHistoryFile = dir.resolve("host-energy-history.jsonl");
		this.historyDays = Math.max(1, historyDays);
		try {
			Files.createDirectories(dir);
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[status] Could not create energy dir {}: {}", dir, e.getMessage());
		}
		this.day = LocalDate.now();
		this.month = YearMonth.now();
		this.startMs = System.currentTimeMillis();
		load();
		loadHistory();
	}

	/**
	 * True while the out-of-process sampler ({@code timesmp-meter.service}) is
	 * writing {@code host-energy.json}. When it is, it is the single source of
	 * truth so the running JVM does not double-count the same wall power.
	 */
	public synchronized boolean externalActive() {
		long now = System.currentTimeMillis();
		if (now - externalCheckedMs < 2_000L) return externalActiveCache;
		externalCheckedMs = now;
		externalActiveCache = false;
		JsonObject h = readHost();
		if (h != null) {
			long sampleMs = h.has("sampleMs") ? h.get("sampleMs").getAsLong()
					: lastModified(hostFile);
			externalActiveCache = sampleMs > 0 && now - sampleMs <= EXTERNAL_STALE_MS;
		}
		return externalActiveCache;
	}

	/** Integrate one power sample; call about once per second. */
	public synchronized void update(double watts, long now) {
		if (externalActive()) return; // the external sampler owns metering
		roll(now);
		if (lastUpdateMs > 0) {
			long dt = now - lastUpdateMs;
			if (dt > 0 && dt <= MAX_GAP_MS && watts > 0) {
				double kwh = watts * dt / MS_PER_KWH;
				dayKwh += kwh;
				monthKwh += kwh;
			}
		} else {
			startMs = now;
		}
		lastUpdateMs = now;
		if (now - lastFlushMs >= FLUSH_MS) flush();
	}

	public synchronized double dayKwh() {
		return externalActive() ? hostDouble("dayKwh") : dayKwh;
	}

	public synchronized double monthKwh() {
		return externalActive() ? hostDouble("monthKwh") : monthKwh;
	}

	public synchronized long startMs() {
		if (externalActive()) {
			JsonObject h = readHost();
			if (h != null && h.has("startMs")) return h.get("startMs").getAsLong();
		}
		return startMs;
	}

	/** Completed days inside the retention window, oldest first. */
	public synchronized List<Row> history() {
		return externalActive() ? externalHistory() : List.copyOf(history);
	}

	/** Reads the external sampler's {@code host-energy.json}, or {@code null}. */
	private JsonObject readHost() {
		if (!Files.isRegularFile(hostFile)) return null;
		try {
			return JsonParser.parseString(Files.readString(hostFile, StandardCharsets.UTF_8)).getAsJsonObject();
		} catch (RuntimeException | IOException e) {
			return null;
		}
	}

	private double hostDouble(String key) {
		JsonObject h = readHost();
		if (h != null && h.has(key)) {
			try {
				return h.get(key).getAsDouble();
			} catch (RuntimeException ignored) {
			}
		}
		return 0;
	}

	/** The sampler's completed-day rows, purged to the retention window. */
	private List<Row> externalHistory() {
		List<Row> rows = new ArrayList<>();
		if (Files.isRegularFile(hostHistoryFile)) {
			try {
				for (String line : Files.readAllLines(hostHistoryFile, StandardCharsets.UTF_8)) {
					if (line.isBlank()) continue;
					JsonObject o = JsonParser.parseString(line).getAsJsonObject();
					rows.add(new Row(o.get("day").getAsString(), o.get("kwh").getAsDouble()));
				}
			} catch (RuntimeException | IOException ignored) {
			}
		}
		LocalDate cutoff = LocalDate.now().minusDays(historyDays);
		rows.removeIf(r -> LocalDate.parse(r.day()).isBefore(cutoff));
		return rows;
	}

	private static long lastModified(Path p) {
		try {
			return Files.getLastModifiedTime(p).toMillis();
		} catch (IOException e) {
			return 0;
		}
	}

	/** JSON array of {@code {day, kwh}} rows for the power endpoint. */
	public synchronized String historyJson() {
		List<Row> rows = history();
		StringBuilder out = new StringBuilder(64 + rows.size() * 40);
		out.append('[');
		for (int i = 0; i < rows.size(); i++) {
			Row r = rows.get(i);
			if (i > 0) out.append(',');
			out.append("{\"day\":\"").append(r.day()).append("\",\"kwh\":")
					.append(String.format(java.util.Locale.ROOT, "%.3f", r.kwh())).append('}');
		}
		return out.append(']').toString();
	}

	/** CSV of the same rows; cost is computed with the current per-kWh price. */
	public synchronized String historyCsv(double pricePerKwh, String currency) {
		List<Row> rows = history();
		StringBuilder out = new StringBuilder(64 + rows.size() * 48);
		out.append("day,kwh,cost");
		if (currency != null && !currency.isBlank()) out.append(',').append(currency);
		out.append('\n');
		for (Row r : rows) {
			out.append(r.day()).append(',')
					.append(String.format(java.util.Locale.ROOT, "%.3f", r.kwh())).append(',')
					.append(String.format(java.util.Locale.ROOT, "%.2f", r.kwh() * pricePerKwh));
			if (currency != null && !currency.isBlank()) out.append(',').append(currency);
			out.append('\n');
		}
		return out.toString();
	}

	public synchronized void flush() {
		if (externalActive()) return; // the sampler owns host-energy.json
		long now = System.currentTimeMillis();
		roll(now);
		lastFlushMs = now;
		JsonObject o = new JsonObject();
		o.addProperty("day", day.toString());
		o.addProperty("month", month.toString());
		o.addProperty("dayKwh", dayKwh);
		o.addProperty("monthKwh", monthKwh);
		o.addProperty("startMs", startMs);
		o.addProperty("savedAt", now);
		try {
			Files.writeString(file, o.toString(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[status] Could not save energy: {}", e.getMessage());
		}
	}

	private void roll(long now) {
		LocalDate today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate();
		YearMonth thisMonth = YearMonth.from(today);
		if (!today.equals(day)) {
			archiveDay(today);
			day = today;
			dayKwh = 0;
		}
		if (!thisMonth.equals(month)) {
			month = thisMonth;
			monthKwh = 0;
		}
	}

	/** Closes the finished day into the history file and drops expired rows. */
	private void archiveDay(LocalDate today) {
		String closed = day.toString();
		boolean replaced = false;
		for (int i = 0; i < history.size(); i++) {
			if (history.get(i).day().equals(closed)) {
				history.set(i, new Row(closed, dayKwh));
				replaced = true;
				break;
			}
		}
		if (!replaced) history.add(new Row(closed, dayKwh));
		purge(today);
		saveHistory();
	}

	/** Keeps only the last {@link #historyDays} days in memory. */
	private void purge(LocalDate today) {
		LocalDate cutoff = today.minusDays(historyDays);
		history.removeIf(r -> LocalDate.parse(r.day()).isBefore(cutoff));
	}

	/** Rewrites the on-disk history from memory (called after every change). */
	private void saveHistory() {
		StringBuilder out = new StringBuilder();
		for (Row r : history) {
			out.append("{\"day\":\"").append(r.day()).append("\",\"kwh\":").append(r.kwh).append("}\n");
		}
		try {
			if (out.isEmpty()) {
				Files.deleteIfExists(historyFile);
			} else {
				Files.writeString(historyFile, out.toString(), StandardCharsets.UTF_8);
			}
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[status] Could not rewrite energy history: {}", e.getMessage());
		}
	}

	private void load() {
		if (!Files.isRegularFile(file)) return;
		try {
			JsonObject o = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
			LocalDate storedDay = LocalDate.parse(o.get("day").getAsString());
			YearMonth storedMonth = YearMonth.parse(o.get("month").getAsString());
			if (storedDay.equals(LocalDate.now())) {
				dayKwh = o.get("dayKwh").getAsDouble();
			}
			if (storedMonth.equals(YearMonth.now())) {
				monthKwh = o.get("monthKwh").getAsDouble();
			}
			if (o.has("startMs")) startMs = o.get("startMs").getAsLong();
		} catch (RuntimeException | IOException e) {
			ClaimMap.LOGGER.warn("[status] Could not read energy.json: {}", e.getMessage());
		}
	}

	private void loadHistory() {
		if (!Files.isRegularFile(historyFile)) return;
		try {
			for (String line : Files.readAllLines(historyFile, StandardCharsets.UTF_8)) {
				if (line.isBlank()) continue;
				JsonObject o = JsonParser.parseString(line).getAsJsonObject();
				history.add(new Row(o.get("day").getAsString(), o.get("kwh").getAsDouble()));
			}
		} catch (RuntimeException | IOException e) {
			ClaimMap.LOGGER.warn("[status] Could not read energy-history.jsonl: {}", e.getMessage());
		}
		purge(LocalDate.now());
		saveHistory();
	}
}
