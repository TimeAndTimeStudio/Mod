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
	private static final double MS_PER_KWH = 3_600_000_000.0;

	private final Path file;
	private final Path historyFile;
	private final int historyDays;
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

	/** Integrate one power sample; call about once per second. */
	public synchronized void update(double watts, long now) {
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
		return dayKwh;
	}

	public synchronized double monthKwh() {
		return monthKwh;
	}

	public synchronized long startMs() {
		return startMs;
	}

	/** Completed days inside the retention window, oldest first. */
	public synchronized List<Row> history() {
		return List.copyOf(history);
	}

	/** JSON array of {@code {day, kwh}} rows for the power endpoint. */
	public synchronized String historyJson() {
		StringBuilder out = new StringBuilder(64 + history.size() * 40);
		out.append('[');
		for (int i = 0; i < history.size(); i++) {
			Row r = history.get(i);
			if (i > 0) out.append(',');
			out.append("{\"day\":\"").append(r.day()).append("\",\"kwh\":")
					.append(String.format(java.util.Locale.ROOT, "%.3f", r.kwh())).append('}');
		}
		return out.append(']').toString();
	}

	/** CSV of the same rows; cost is computed with the current per-kWh price. */
	public synchronized String historyCsv(double pricePerKwh, String currency) {
		StringBuilder out = new StringBuilder(64 + history.size() * 48);
		out.append("day,kwh,cost");
		if (currency != null && !currency.isBlank()) out.append(',').append(currency);
		out.append('\n');
		for (Row r : history) {
			out.append(r.day()).append(',')
					.append(String.format(java.util.Locale.ROOT, "%.3f", r.kwh())).append(',')
					.append(String.format(java.util.Locale.ROOT, "%.2f", r.kwh() * pricePerKwh));
			if (currency != null && !currency.isBlank()) out.append(',').append(currency);
			out.append('\n');
		}
		return out.toString();
	}

	public synchronized void flush() {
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
