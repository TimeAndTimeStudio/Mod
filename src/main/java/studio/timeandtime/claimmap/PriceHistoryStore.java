package studio.timeandtime.claimmap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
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
import java.util.List;

/**
 * Append-only daily price history: one JSONL file per day under
 * {@code config/timesmp/market/price-history-YYYY-MM-DD.jsonl}.
 *
 * <p>Each line records the sell price after the dynamic multiplier at the
 * moment of a sale/decay/buy, plus the prices players pay:
 * <pre>{"t":..., "itemId":"...", "price":<sell price>, "sold":<units sold>,
 *       "multiplier":<0..1>, "buy":<system buy price>?, "shop":<warehouse price>?}</pre>
 *
 * <p>{@code buy} and {@code shop} are optional so lines written before they
 * existed still parse (they read back as 0 = "not recorded").
 *
 * <p>This is the durable source for the price/volume/multiplier charts (the
 * in-memory 50-point ring in {@link PriceService} is only a convenience).
 * Files older than {@code keepDays} days are purged. Reads are bounded and
 * run on the HTTP thread, never touching live game state.
 */
public final class PriceHistoryStore {
	public record Point(long t, String itemId, double price, int sold, double multiplier,
	                    double buy, double shop) {
	}

	private static final Gson GSON = new GsonBuilder().create();
	private static final DateTimeFormatter DATE = DateTimeFormatter.ISO_LOCAL_DATE;
	private static final long HOUR_MS = 3_600_000L;
	private static final int MAX_READ_POINTS = 50_000;

	private final Path dir;
	private final int keepDays;
	private final Object writeLock = new Object();
	private long lastPurgeMs;

	public PriceHistoryStore(Path dir, int keepDays) {
		this.dir = dir;
		this.keepDays = Math.max(1, keepDays);
		try {
			Files.createDirectories(dir);
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[timesmp] Could not create market dir {}: {}", dir, e.getMessage());
		}
		purge();
	}

	public Path dir() {
		return dir;
	}

	/** Appends one point without buy/shop prices (older callers/tests). */
	public void append(long t, String rawItemId, double price, int sold, double multiplier) {
		append(t, rawItemId, price, sold, multiplier, 0.0, 0.0);
	}

	/**
	 * Appends one point; safe to call from the server thread. {@code buy} is the
	 * system shop buy price and {@code shop} the warehouse shop price; 0 means
	 * "not recorded" and is omitted from the file.
	 */
	public void append(long t, String rawItemId, double price, int sold, double multiplier,
	                   double buy, double shop) {
		String itemId = PriceService.normalize(rawItemId);
		if (itemId.isEmpty()) return;
		double p = Double.isFinite(price) && price > 0.0 ? price : 0.0;
		double m = Double.isFinite(multiplier) && multiplier > 0.0 ? multiplier : 1.0;
		double b = Double.isFinite(buy) && buy > 0.0 ? buy : 0.0;
		double s = Double.isFinite(shop) && shop > 0.0 ? shop : 0.0;

		JsonObject o = new JsonObject();
		o.addProperty("t", t);
		o.addProperty("itemId", itemId);
		o.addProperty("price", round(p, 2));
		o.addProperty("sold", Math.max(0, sold));
		o.addProperty("multiplier", round(m, 4));
		if (b > 0.0) o.addProperty("buy", round(b, 2));
		if (s > 0.0) o.addProperty("shop", round(s, 2));

		Path file = fileFor(t);
		synchronized (writeLock) {
			try {
				Files.writeString(file, GSON.toJson(o) + "\n", StandardCharsets.UTF_8,
						StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE);
			} catch (IOException e) {
				ClaimMap.LOGGER.warn("[timesmp] Could not append price history: {}", e.getMessage());
			}
		}

		long now = System.currentTimeMillis();
		if (now - lastPurgeMs > HOUR_MS) {
			lastPurgeMs = now;
			purge();
		}
	}

	/**
	 * Reads the points for one item in {@code [fromMs, toMs]}, oldest first.
	 * The result is capped at {@value #MAX_READ_POINTS} newest points so a very
	 * active item cannot exhaust memory on the HTTP thread.
	 */
	public List<Point> read(String rawItemId, long fromMs, long toMs) {
		List<Point> out = new ArrayList<>();
		String itemId = PriceService.normalize(rawItemId);
		if (itemId.isEmpty() || fromMs > toMs) return out;

		LocalDate start = Instant.ofEpochMilli(fromMs).atZone(ZoneId.systemDefault()).toLocalDate();
		LocalDate end = Instant.ofEpochMilli(toMs).atZone(ZoneId.systemDefault()).toLocalDate();
		LocalDate today = LocalDate.now();
		if (end.isAfter(today)) end = today;

		for (LocalDate date = start; !date.isAfter(end); date = date.plusDays(1)) {
			Path file = dir.resolve("price-history-" + date.format(DATE) + ".jsonl");
			if (!Files.isRegularFile(file)) continue;
			try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
				String line;
				while ((line = reader.readLine()) != null) {
					Point p = parse(line);
					if (p == null) continue;
					if (!p.itemId().equals(itemId)) continue;
					if (p.t() < fromMs || p.t() > toMs) continue;
					out.add(p);
				}
			} catch (IOException e) {
				ClaimMap.LOGGER.warn("[timesmp] Could not read {}: {}", file.getFileName(), e.getMessage());
			}
		}

		out.sort((a, b) -> Long.compare(a.t(), b.t()));
		if (out.size() > MAX_READ_POINTS) {
			out = new ArrayList<>(out.subList(out.size() - MAX_READ_POINTS, out.size()));
		}
		return out;
	}

	/** Deletes day files older than {@code keepDays}. */
	public void purge() {
		LocalDate cutoff = LocalDate.now().minusDays(keepDays);
		try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "price-history-*.jsonl")) {
			for (Path file : files) {
				String name = file.getFileName().toString();
				String datePart = name.substring("price-history-".length(), name.length() - ".jsonl".length());
				try {
					LocalDate date = LocalDate.parse(datePart, DATE);
					if (date.isBefore(cutoff)) Files.deleteIfExists(file);
				} catch (DateTimeParseException | IOException ignored) {
				}
			}
		} catch (IOException ignored) {
		}
	}

	private Path fileFor(long t) {
		LocalDate date = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate();
		return dir.resolve("price-history-" + date.format(DATE) + ".jsonl");
	}

	private static Point parse(String line) {
		if (line == null || line.isBlank()) return null;
		try {
			JsonObject o = JsonParser.parseString(line.trim()).getAsJsonObject();
			if (!o.has("itemId")) return null;
			String itemId = PriceService.normalize(o.get("itemId").getAsString());
			if (itemId.isEmpty()) return null;
			long t = o.has("t") ? o.get("t").getAsLong() : 0L;
			double price = o.has("price") ? o.get("price").getAsDouble() : 0.0;
			int sold = o.has("sold") ? o.get("sold").getAsInt() : 0;
			double multiplier = o.has("multiplier") ? o.get("multiplier").getAsDouble() : 1.0;
			double buy = o.has("buy") ? o.get("buy").getAsDouble() : 0.0;
			double shop = o.has("shop") ? o.get("shop").getAsDouble() : 0.0;
			return new Point(t, itemId, price, Math.max(0, sold), multiplier, buy, shop);
		} catch (RuntimeException e) {
			return null;
		}
	}

	private static double round(double v, int digits) {
		double f = Math.pow(10, digits);
		return Math.round(v * f) / f;
	}
}