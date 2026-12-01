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

/**
 * Accumulates estimated energy use while the server is running and persists the
 * running totals to {@code config/timesmp/status/energy.json}. Downtime between
 * runs is not counted (the machine may still be on, but the server is not).
 */
public final class EnergyMeter {
	private static final long MAX_GAP_MS = 300_000L;
	private static final long FLUSH_MS = 60_000L;
	private static final double MS_PER_KWH = 3_600_000_000.0;

	private final Path file;
	private LocalDate day;
	private YearMonth month;
	private double dayKwh;
	private double monthKwh;
	private long lastUpdateMs;
	private long lastFlushMs;
	private long startMs;

	public EnergyMeter(Path dir) {
		this.file = dir.resolve("energy.json");
		try {
			Files.createDirectories(dir);
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[status] Could not create energy dir {}: {}", dir, e.getMessage());
		}
		this.day = LocalDate.now();
		this.month = YearMonth.now();
		this.startMs = System.currentTimeMillis();
		load();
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
			day = today;
			dayKwh = 0;
		}
		if (!thisMonth.equals(month)) {
			month = thisMonth;
			monthKwh = 0;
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
}