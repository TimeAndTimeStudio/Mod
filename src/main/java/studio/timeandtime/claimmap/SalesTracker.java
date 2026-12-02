package studio.timeandtime.claimmap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * Tracks player sales to the shop and market, persisting to {@code sales.jsonl}.
 * Used by admin audit, player sales history, and dynamic pricing.
 */
public final class SalesTracker {
	private static final Gson GSON = new GsonBuilder().create();
	private static final int MAX_IN_MEMORY = 2000;

	public record SaleRecord(
			String id,
			long t,
			String player,
			String uuid,
			String itemId,
			String label,
			int count,
			long earned,
			long unitPrice,
			String source
	) {}

	public record SalesSummary(
			long totalSoldItems,
			long totalCoinsPaid,
			long totalTransactions,
			List<Map<String, Object>> topItems,
			List<Map<String, Object>> topSellers
	) {}

	/**
	 * Per-player aggregate used by the {@code /sb sales} page. {@code coins} is
	 * display-only; the ranking is by {@code items} (total pieces sold).
	 */
	public record PlayerTotal(
			String uuid,
			String name,
			long items,
			long coins,
			long transactions,
			long updatedAt
	) {}

	private static final int DEFAULT_REBUILD_MAX_SCAN = 20_000;
	private static final long TOTALS_FLUSH_DELAY_MS = 5_000;

	private final Path file;
	private final Path totalsFile;
	private final int rebuildMaxScan;
	private final LongSupplier now;
	private final Object fileLock = new Object();
	private final List<SaleRecord> inMemory = new CopyOnWriteArrayList<>();
	private final Map<String, MutableTotal> totals = new ConcurrentHashMap<>();
	private final AtomicBoolean totalsFlushScheduled = new AtomicBoolean();
	private final ScheduledExecutorService totalsWriter;

	public SalesTracker(Path dir, LongSupplier now) {
		this(dir, now, DEFAULT_REBUILD_MAX_SCAN);
	}

	public SalesTracker(Path dir, LongSupplier now, int rebuildMaxScan) {
		this.file = dir.resolve("sales.jsonl");
		this.totalsFile = dir.resolve("sales-totals.json");
		this.now = now;
		this.rebuildMaxScan = Math.max(100, rebuildMaxScan);
		this.totalsWriter = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "timesmp-sales-totals");
			t.setDaemon(true);
			return t;
		});
		loadExisting();
		loadTotals();
	}

	private static final class MutableTotal {
		private String uuid;
		private String name;
		private long items;
		private long coins;
		private long transactions;
		private long updatedAt;

		private MutableTotal(String uuid, String name) {
			this.uuid = uuid == null ? "" : uuid;
			this.name = name == null ? "" : name;
		}

		private synchronized void add(SaleRecord record) {
			if (record.player() != null && !record.player().isBlank()) name = record.player();
			if (record.uuid() != null && !record.uuid().isBlank()) uuid = record.uuid();
			items += record.count();
			coins += record.earned();
			transactions += 1L;
			updatedAt = record.t();
		}

		private synchronized PlayerTotal snapshot() {
			return new PlayerTotal(uuid, name, items, coins, transactions, updatedAt);
		}
	}

	private void loadExisting() {
		if (!Files.exists(file)) return;
		try {
			List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
			int start = Math.max(0, lines.size() - MAX_IN_MEMORY);
			for (int i = start; i < lines.size(); i++) {
				String line = lines.get(i).trim();
				if (line.isEmpty()) continue;
				try {
					JsonObject o = JsonParser.parseString(line).getAsJsonObject();
					SaleRecord r = parseRecord(o);
					if (r != null) inMemory.add(r);
				} catch (Exception ignored) {}
			}
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[timesmp] Could not read sales.jsonl: {}", e.getMessage());
		}
	}

	private void loadTotals() {
		if (Files.isRegularFile(totalsFile)) {
			try {
				JsonObject root = JsonParser.parseString(Files.readString(totalsFile, StandardCharsets.UTF_8))
						.getAsJsonObject();
				long scale = root.has("scale") ? root.get("scale").getAsLong() : 1L;
				JsonObject players = root.getAsJsonObject("players");
				if (scale == Money.SCALE && players != null) {
					for (String key : players.keySet()) {
						JsonObject p = players.getAsJsonObject(key);
						if (p == null) continue;
						MutableTotal total = new MutableTotal(
								p.has("uuid") ? p.get("uuid").getAsString() : "",
								p.has("name") ? p.get("name").getAsString() : "");
						total.items = p.has("items") ? p.get("items").getAsLong() : 0L;
						total.coins = p.has("coins") ? p.get("coins").getAsLong() : 0L;
						total.transactions = p.has("transactions") ? p.get("transactions").getAsLong() : 0L;
						total.updatedAt = p.has("updatedAt") ? p.get("updatedAt").getAsLong() : 0L;
						totals.put(key, total);
					}
					return;
				}
			} catch (Exception e) {
				ClaimMap.LOGGER.warn("[timesmp] Could not read sales-totals.json ({}), rebuilding", e.getMessage());
			}
		}
		rebuildTotalsFromLog();
	}

	/**
	 * Rebuilds {@code sales-totals.json} from the tail of {@code sales.jsonl}.
	 * Used once on startup when the summary file is missing or corrupt.
	 */
	private void rebuildTotalsFromLog() {
		totals.clear();
		if (!Files.isRegularFile(file)) {
			flushTotals();
			return;
		}
		Deque<String> recent = new ArrayDeque<>();
		synchronized (fileLock) {
			try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
				String line;
				while ((line = reader.readLine()) != null) {
					String trimmed = line.trim();
					if (trimmed.isEmpty()) continue;
					recent.addLast(trimmed);
					if (recent.size() > rebuildMaxScan) recent.removeFirst();
				}
			} catch (IOException e) {
				ClaimMap.LOGGER.warn("[timesmp] Could not rebuild sales totals: {}", e.getMessage());
				return;
			}
		}
		for (String line : recent) {
			try {
				SaleRecord record = parseRecord(JsonParser.parseString(line).getAsJsonObject());
				if (record != null) applyToTotals(record);
			} catch (RuntimeException ignored) {
				// Skip malformed rows; the rest of the summary is still useful.
			}
		}
		flushTotals();
		ClaimMap.LOGGER.info("[timesmp] Rebuilt sales totals for {} player(s) from sales.jsonl", totals.size());
	}

	private static String totalsKey(SaleRecord record) {
		if (record.uuid() != null && !record.uuid().isBlank()) return record.uuid();
		String name = record.player() == null ? "" : record.player().trim().toLowerCase(Locale.ROOT);
		return "name:" + name;
	}

	private void applyToTotals(SaleRecord record) {
		totals.computeIfAbsent(totalsKey(record),
				k -> new MutableTotal(record.uuid(), record.player())).add(record);
	}

	private void scheduleTotalsFlush() {
		if (!totalsFlushScheduled.compareAndSet(false, true)) return;
		totalsWriter.schedule(() -> {
			totalsFlushScheduled.set(false);
			try {
				flushTotals();
			} catch (Exception e) {
				ClaimMap.LOGGER.warn("[timesmp] Could not write sales-totals.json: {}", e.getMessage());
			}
		}, TOTALS_FLUSH_DELAY_MS, TimeUnit.MILLISECONDS);
	}

	/** Writes {@code sales-totals.json} immediately (normally debounced 5 s). */
	public void flushTotals() {
		JsonObject root = new JsonObject();
		root.addProperty("scale", Money.SCALE);
		root.addProperty("updatedAt", now.getAsLong());
		JsonObject players = new JsonObject();
		for (Map.Entry<String, MutableTotal> e : totals.entrySet()) {
			PlayerTotal total = e.getValue().snapshot();
			JsonObject p = new JsonObject();
			p.addProperty("uuid", total.uuid());
			p.addProperty("name", total.name());
			p.addProperty("items", total.items());
			p.addProperty("coins", total.coins());
			p.addProperty("transactions", total.transactions());
			p.addProperty("updatedAt", total.updatedAt());
			players.add(e.getKey(), p);
		}
		root.add("players", players);
		String json = GSON.toJson(root);
		synchronized (fileLock) {
			try {
				Path parent = totalsFile.getParent();
				if (parent != null) Files.createDirectories(parent);
				Path tmp = totalsFile.resolveSibling(totalsFile.getFileName() + ".tmp");
				Files.writeString(tmp, json, StandardCharsets.UTF_8,
						StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
				try {
					Files.move(tmp, totalsFile, StandardCopyOption.REPLACE_EXISTING,
							StandardCopyOption.ATOMIC_MOVE);
				} catch (AtomicMoveNotSupportedException e) {
					Files.move(tmp, totalsFile, StandardCopyOption.REPLACE_EXISTING);
				}
			} catch (IOException e) {
				ClaimMap.LOGGER.warn("[timesmp] Could not write sales-totals.json: {}", e.getMessage());
			}
		}
	}

	/** Per-player sales totals, highest item count first (then coins, then name). */
	public List<PlayerTotal> playerTotals() {
		List<PlayerTotal> out = new ArrayList<>(totals.size());
		for (MutableTotal total : totals.values()) out.add(total.snapshot());
		out.sort(Comparator.comparingLong(PlayerTotal::items).reversed()
				.thenComparing(Comparator.comparingLong(PlayerTotal::coins).reversed())
				.thenComparing(PlayerTotal::name, String.CASE_INSENSITIVE_ORDER));
		return out;
	}

	private SaleRecord parseRecord(JsonObject o) {
		if (o == null) return null;
		String id = o.has("id") ? o.get("id").getAsString() : "";
		long t = o.has("t") ? o.get("t").getAsLong() : 0L;
		String player = o.has("player") ? o.get("player").getAsString() : "unknown";
		String uuid = o.has("uuid") ? o.get("uuid").getAsString() : "";
		String itemId = o.has("itemId") ? o.get("itemId").getAsString() : "";
		String label = o.has("label") ? o.get("label").getAsString() : itemId;
		int count = o.has("count") ? o.get("count").getAsInt() : 0;
		long earned = o.has("earned") ? o.get("earned").getAsLong() : 0L;
		long unitPrice = o.has("unitPrice") ? o.get("unitPrice").getAsLong() : (count > 0 ? earned / count : 0L);
		long storedScale = o.has("scale") ? o.get("scale").getAsLong() : 1L;
		if (storedScale != Money.SCALE) {
			earned = rescale(earned, storedScale);
			unitPrice = rescale(unitPrice, storedScale);
		}
		String source = o.has("source") ? o.get("source").getAsString() : "shop";
		return new SaleRecord(id, t, player, uuid, itemId, label, count, earned, unitPrice, source);
	}

	private static long rescale(long value, long fromScale) {
		if (fromScale == Money.SCALE) return value;
		if (fromScale <= 0) return value;
		try {
			return Math.multiplyExact(value, (long) Money.SCALE) / fromScale;
		} catch (ArithmeticException e) {
			return value;
		}
	}

	public SaleRecord record(UUID playerUuid, String playerName, String itemId, String label,
	                         int count, long earned, long unitPrice, String source) {
		long t = now.getAsLong();
		String id = "sale_" + t + "_" + (playerUuid != null ? playerUuid.toString().substring(0, 8) : "x") + "_" + inMemory.size();
		SaleRecord record = new SaleRecord(
				id,
				t,
				playerName == null || playerName.isBlank() ? "Unknown" : playerName,
				playerUuid != null ? playerUuid.toString() : "",
				PriceService.normalize(itemId),
				label == null || label.isBlank() ? itemId : label,
				Math.max(1, count),
				Math.max(0, earned),
				Math.max(0, unitPrice),
				source == null ? "shop" : source
		);

		inMemory.add(record);
		if (inMemory.size() > MAX_IN_MEMORY * 2) {
			while (inMemory.size() > MAX_IN_MEMORY) {
				inMemory.remove(0);
			}
		}

		JsonObject o = new JsonObject();
		o.addProperty("id", record.id());
		o.addProperty("t", record.t());
		o.addProperty("player", record.player());
		o.addProperty("uuid", record.uuid());
		o.addProperty("itemId", record.itemId());
		o.addProperty("label", record.label());
		o.addProperty("count", record.count());
		o.addProperty("earned", record.earned());
		o.addProperty("unitPrice", record.unitPrice());
		o.addProperty("scale", Money.SCALE);
		o.addProperty("source", record.source());

		String line = GSON.toJson(o) + "\n";
		synchronized (fileLock) {
			try {
				Path parent = file.getParent();
				if (parent != null) Files.createDirectories(parent);
				Files.writeString(file, line, StandardCharsets.UTF_8,
						StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE);
			} catch (IOException e) {
				ClaimMap.LOGGER.error("[timesmp] Could not append to sales.jsonl", e);
			}
		}
		applyToTotals(record);
		scheduleTotalsFlush();
		return record;
	}

	public List<SaleRecord> tail(int limit, String filterPlayer, String filterItem) {
		String fPlayer = filterPlayer == null ? "" : filterPlayer.trim().toLowerCase(Locale.ROOT);
		String fItem = filterItem == null ? "" : filterItem.trim().toLowerCase(Locale.ROOT);

		List<SaleRecord> matches = new ArrayList<>();
		for (int i = inMemory.size() - 1; i >= 0; i--) {
			SaleRecord r = inMemory.get(i);
			if (!fPlayer.isEmpty() && !r.player().toLowerCase(Locale.ROOT).contains(fPlayer)) continue;
			if (!fItem.isEmpty() && !r.itemId().toLowerCase(Locale.ROOT).contains(fItem) && !r.label().toLowerCase(Locale.ROOT).contains(fItem)) continue;
			matches.add(r);
			if (matches.size() >= limit) break;
		}
		return matches;
	}

	/**
	 * Reads sales from disk in {@code [fromMs, toMs]} (newest first), for the
	 * read-only status API. Only the last {@code maxScan} lines are parsed so a
	 * large history cannot block the HTTP thread.
	 */
	public List<SaleRecord> readRange(long fromMs, long toMs, String filterPlayer, String filterItem,
	                                  int limit, int maxScan) {
		List<SaleRecord> out = new ArrayList<>();
		if (limit <= 0 || !Files.exists(file)) return out;

		String fPlayer = filterPlayer == null ? "" : filterPlayer.trim().toLowerCase(Locale.ROOT);
		String fItem = filterItem == null ? "" : filterItem.trim().toLowerCase(Locale.ROOT);
		int cap = Math.max(1, maxScan);

		Deque<String> recent = new ArrayDeque<>();
		synchronized (fileLock) {
			try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
				String line;
				while ((line = reader.readLine()) != null) {
					String trimmed = line.trim();
					if (trimmed.isEmpty()) continue;
					recent.addLast(trimmed);
					if (recent.size() > cap) recent.removeFirst();
				}
			} catch (IOException e) {
				ClaimMap.LOGGER.warn("[timesmp] Could not read sales.jsonl: {}", e.getMessage());
				return out;
			}
		}

		List<String> lines = new ArrayList<>(recent);
		for (int i = lines.size() - 1; i >= 0 && out.size() < limit; i--) {
			SaleRecord r;
			try {
				r = parseRecord(JsonParser.parseString(lines.get(i)).getAsJsonObject());
			} catch (RuntimeException e) {
				continue;
			}
			if (r == null) continue;
			if (r.t() < fromMs || r.t() > toMs) continue;
			if (!fPlayer.isEmpty() && !r.player().toLowerCase(Locale.ROOT).contains(fPlayer)) continue;
			if (!fItem.isEmpty()
					&& !r.itemId().toLowerCase(Locale.ROOT).contains(fItem)
					&& !r.label().toLowerCase(Locale.ROOT).contains(fItem)) continue;
			out.add(r);
		}
		return out;
	}

	/** Per-item totals for the sales tab ({@code /api/sales/items}). */
	public List<Map<String, Object>> itemStats(List<SaleRecord> records) {
		Map<String, long[]> money = new HashMap<>();
		Map<String, long[]> units = new HashMap<>();
		Map<String, String> labels = new HashMap<>();
		for (SaleRecord r : records) {
			String key = r.itemId();
			labels.putIfAbsent(key, r.label());
			long[] m = money.computeIfAbsent(key, k -> new long[]{0L, Long.MAX_VALUE, 0L});
			m[0] += r.earned();
			m[1] = Math.min(m[1], r.unitPrice());
			m[2] = Math.max(m[2], r.unitPrice());
			long[] u = units.computeIfAbsent(key, k -> new long[]{0L, 0L});
			u[0] += r.count();
			u[1] += 1L;
		}

		List<Map<String, Object>> out = new ArrayList<>();
		for (Map.Entry<String, long[]> e : money.entrySet()) {
			long[] m = e.getValue();
			long[] u = units.getOrDefault(e.getKey(), new long[]{0L, 0L});
			Map<String, Object> row = new LinkedHashMap<>();
			row.put("itemId", e.getKey());
			row.put("label", labels.getOrDefault(e.getKey(), e.getKey()));
			row.put("count", u[0]);
			row.put("transactions", u[1]);
			row.put("earned", Money.toEria(m[0]));
			row.put("avgUnitPrice", u[0] > 0 ? Money.toEria(m[0]) / u[0] : 0.0);
			row.put("minUnitPrice", Money.toEria(m[1] == Long.MAX_VALUE ? 0L : m[1]));
			row.put("maxUnitPrice", Money.toEria(m[2]));
			out.add(row);
		}
		out.sort((a, b) -> Double.compare((double) b.get("earned"), (double) a.get("earned")));
		return out;
	}

	public SalesSummary summary() {
		return summary(inMemory);
	}

	public SalesSummary summary(List<SaleRecord> records) {
		long totalSoldItems = 0;
		long totalCoinsPaid = 0;
		long totalTransactions = records.size();

		Map<String, Long> itemCounts = new HashMap<>();
		Map<String, Long> itemEarned = new HashMap<>();
		Map<String, String> itemLabels = new HashMap<>();

		Map<String, Long> playerCounts = new HashMap<>();
		Map<String, Long> playerEarned = new HashMap<>();

		for (SaleRecord r : records) {
			totalSoldItems += r.count();
			totalCoinsPaid += r.earned();

			itemCounts.merge(r.itemId(), (long) r.count(), Long::sum);
			itemEarned.merge(r.itemId(), r.earned(), Long::sum);
			itemLabels.putIfAbsent(r.itemId(), r.label());

			playerCounts.merge(r.player(), (long) r.count(), Long::sum);
			playerEarned.merge(r.player(), r.earned(), Long::sum);
		}

		List<Map<String, Object>> topItems = new ArrayList<>();
		itemEarned.entrySet().stream()
				.sorted(Map.Entry.<String, Long>comparingByValue().reversed())
				.limit(10)
				.forEach(e -> {
					Map<String, Object> m = new LinkedHashMap<>();
					m.put("itemId", e.getKey());
					m.put("label", itemLabels.getOrDefault(e.getKey(), e.getKey()));
					m.put("earned", e.getValue());
					m.put("count", itemCounts.getOrDefault(e.getKey(), 0L));
					topItems.add(m);
				});

		List<Map<String, Object>> topSellers = new ArrayList<>();
		playerEarned.entrySet().stream()
				.sorted(Map.Entry.<String, Long>comparingByValue().reversed())
				.limit(10)
				.forEach(e -> {
					Map<String, Object> m = new LinkedHashMap<>();
					m.put("player", e.getKey());
					m.put("earned", e.getValue());
					m.put("count", playerCounts.getOrDefault(e.getKey(), 0L));
					topSellers.add(m);
				});

		return new SalesSummary(totalSoldItems, totalCoinsPaid, totalTransactions, topItems, topSellers);
	}
}
