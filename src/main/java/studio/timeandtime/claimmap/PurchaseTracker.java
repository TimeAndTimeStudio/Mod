package studio.timeandtime.claimmap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Buyer-side mirror of {@link SalesTracker}: one append-only {@code
 * purchases.jsonl} line per successful purchase (market, shop, auction).
 */
public final class PurchaseTracker {
	private static final Gson GSON = new GsonBuilder().create();
	private static final int MAX_IN_MEMORY = 2000;

	public record PurchaseRecord(
			String id,
			long t,
			String buyer,
			String uuid,
			String seller,
			String sellerUuid,
			String itemId,
			String label,
			int count,
			long spent,
			long unitPrice,
			String source,
			String ref
	) {}

	public record PurchaseSummary(
			long totalItems,
			long totalSpent,
			long totalTransactions,
			List<Map<String, Object>> topItems,
			List<Map<String, Object>> topBuyers
	) {}

	private final Path file;
	private final LongSupplier clock;
	private final Object fileLock = new Object();
	private final List<PurchaseRecord> inMemory = new ArrayList<>();

	public PurchaseTracker(Path dir, LongSupplier clock) {
		this.file = dir.resolve("purchases.jsonl");
		this.clock = clock;
		loadExisting();
	}

	private void loadExisting() {
		if (!Files.exists(file)) return;
		try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			Deque<PurchaseRecord> recent = new ArrayDeque<>();
			String line;
			while ((line = reader.readLine()) != null) {
				String trimmed = line.trim();
				if (trimmed.isEmpty()) continue;
				try {
					PurchaseRecord r = parseRecord(JsonParser.parseString(trimmed).getAsJsonObject());
					if (r == null) continue;
					recent.addLast(r);
					if (recent.size() > MAX_IN_MEMORY) recent.removeFirst();
				} catch (RuntimeException ignored) {
				}
			}
			synchronized (inMemory) {
				inMemory.clear();
				inMemory.addAll(recent);
			}
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[timesmp] Could not read purchases.jsonl: {}", e.getMessage());
		}
	}

	private static PurchaseRecord parseRecord(JsonObject o) {
		if (o == null) return null;
		String id = o.has("id") ? o.get("id").getAsString() : "";
		long t = o.has("t") ? o.get("t").getAsLong() : 0L;
		String buyer = o.has("buyer") ? o.get("buyer").getAsString() : "unknown";
		String uuid = o.has("uuid") ? o.get("uuid").getAsString() : "";
		String seller = o.has("seller") ? o.get("seller").getAsString() : "";
		String sellerUuid = o.has("sellerUuid") ? o.get("sellerUuid").getAsString() : "";
		String itemId = o.has("itemId") ? o.get("itemId").getAsString() : "";
		String label = o.has("label") ? o.get("label").getAsString() : itemId;
		int count = o.has("count") ? o.get("count").getAsInt() : 0;
		long spent = o.has("spent") ? o.get("spent").getAsLong() : 0L;
		long unitPrice = o.has("unitPrice") ? o.get("unitPrice").getAsLong() : (count > 0 ? spent / count : 0L);
		long storedScale = o.has("scale") ? o.get("scale").getAsLong() : 1L;
		if (storedScale != Money.SCALE) {
			spent = rescale(spent, storedScale);
			unitPrice = rescale(unitPrice, storedScale);
		}
		String source = o.has("source") ? o.get("source").getAsString() : "shop";
		String ref = o.has("ref") ? o.get("ref").getAsString() : "";
		return new PurchaseRecord(id, t, buyer, uuid, seller, sellerUuid, itemId, label, count, spent, unitPrice,
				source, ref);
	}

	private static long rescale(long value, long fromScale) {
		if (fromScale == Money.SCALE || fromScale <= 0) return value;
		try {
			return Math.multiplyExact(value, (long) Money.SCALE) / fromScale;
		} catch (ArithmeticException e) {
			return value;
		}
	}

	public PurchaseRecord record(UUID buyerUuid, String buyerName, UUID sellerUuid, String sellerName,
	                             String itemId, String label, int count, long spent, String source, String ref) {
		long t = clock.getAsLong();
		int n;
		synchronized (inMemory) {
			n = inMemory.size();
		}
		String id = "pur_" + t + "_"
				+ (buyerUuid != null ? buyerUuid.toString().substring(0, 8) : "x") + "_" + n;
		int safeCount = Math.max(1, count);
		PurchaseRecord record = new PurchaseRecord(
				id,
				t,
				buyerName == null || buyerName.isBlank() ? "ผู้เล่น" : buyerName,
				buyerUuid != null ? buyerUuid.toString() : "",
				sellerName == null || sellerName.isBlank() ? ConsignmentManager.SERVER : sellerName,
				sellerUuid != null ? sellerUuid.toString() : "",
				PriceService.normalize(itemId),
				label == null || label.isBlank() ? itemId : label,
				safeCount,
				Math.max(0, spent),
				Math.max(0, spent / safeCount),
				source == null ? "shop" : source,
				ref == null ? "" : ref
		);

		synchronized (inMemory) {
			inMemory.add(record);
			while (inMemory.size() > MAX_IN_MEMORY) inMemory.remove(0);
		}

		JsonObject o = new JsonObject();
		o.addProperty("id", record.id());
		o.addProperty("t", record.t());
		o.addProperty("buyer", record.buyer());
		o.addProperty("uuid", record.uuid());
		o.addProperty("seller", record.seller());
		o.addProperty("sellerUuid", record.sellerUuid());
		o.addProperty("itemId", record.itemId());
		o.addProperty("label", record.label());
		o.addProperty("count", record.count());
		o.addProperty("spent", record.spent());
		o.addProperty("unitPrice", record.unitPrice());
		o.addProperty("scale", Money.SCALE);
		o.addProperty("source", record.source());
		o.addProperty("ref", record.ref());

		String line = GSON.toJson(o) + "\n";
		synchronized (fileLock) {
			try {
				Path parent = file.getParent();
				if (parent != null) Files.createDirectories(parent);
				Files.writeString(file, line, StandardCharsets.UTF_8,
						StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE);
			} catch (IOException e) {
				ClaimMap.LOGGER.error("[timesmp] Could not append to purchases.jsonl", e);
			}
		}
		return record;
	}

	/** Reads purchases from disk in {@code [fromMs, toMs]} (newest first), bounded by {@code maxScan}. */
	public List<PurchaseRecord> readRange(long fromMs, long toMs, String filterPlayer, String filterItem,
	                                      int limit, int maxScan) {
		List<PurchaseRecord> out = new ArrayList<>();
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
				ClaimMap.LOGGER.warn("[timesmp] Could not read purchases.jsonl: {}", e.getMessage());
				return out;
			}
		}

		List<String> lines = new ArrayList<>(recent);
		for (int i = lines.size() - 1; i >= 0 && out.size() < limit; i--) {
			PurchaseRecord r;
			try {
				r = parseRecord(JsonParser.parseString(lines.get(i)).getAsJsonObject());
			} catch (RuntimeException e) {
				continue;
			}
			if (r == null) continue;
			if (r.t() < fromMs || r.t() > toMs) continue;
			if (!fPlayer.isEmpty() && !r.buyer().toLowerCase(Locale.ROOT).contains(fPlayer)) continue;
			if (!fItem.isEmpty()
					&& !r.itemId().toLowerCase(Locale.ROOT).contains(fItem)
					&& !r.label().toLowerCase(Locale.ROOT).contains(fItem)) continue;
			out.add(r);
		}
		return out;
	}

	/** Per-item totals for the purchases tab ({@code /api/purchases/items}). */
	public List<Map<String, Object>> itemStats(List<PurchaseRecord> records) {
		Map<String, long[]> money = new HashMap<>();
		Map<String, long[]> units = new HashMap<>();
		Map<String, String> labels = new HashMap<>();
		for (PurchaseRecord r : records) {
			String key = r.itemId();
			labels.putIfAbsent(key, r.label());
			long[] m = money.computeIfAbsent(key, k -> new long[]{0L, Long.MAX_VALUE, 0L});
			m[0] += r.spent();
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
			row.put("spent", Money.toEria(m[0]));
			row.put("avgUnitPrice", u[0] > 0 ? Money.toEria(m[0]) / u[0] : 0.0);
			row.put("minUnitPrice", Money.toEria(m[1] == Long.MAX_VALUE ? 0L : m[1]));
			row.put("maxUnitPrice", Money.toEria(m[2]));
			out.add(row);
		}
		out.sort((a, b) -> Double.compare((double) b.get("spent"), (double) a.get("spent")));
		return out;
	}

	public PurchaseSummary summary(List<PurchaseRecord> records) {
		long totalItems = 0;
		long totalSpent = 0;
		long totalTransactions = records.size();

		Map<String, Long> itemCounts = new HashMap<>();
		Map<String, Long> itemSpent = new HashMap<>();
		Map<String, String> itemLabels = new HashMap<>();

		Map<String, Long> buyerCounts = new HashMap<>();
		Map<String, Long> buyerSpent = new HashMap<>();

		for (PurchaseRecord r : records) {
			totalItems += r.count();
			totalSpent += r.spent();

			itemCounts.merge(r.itemId(), (long) r.count(), Long::sum);
			itemSpent.merge(r.itemId(), r.spent(), Long::sum);
			itemLabels.putIfAbsent(r.itemId(), r.label());

			buyerCounts.merge(r.buyer(), (long) r.count(), Long::sum);
			buyerSpent.merge(r.buyer(), r.spent(), Long::sum);
		}

		List<Map<String, Object>> topItems = new ArrayList<>();
		itemSpent.entrySet().stream()
				.sorted(Map.Entry.<String, Long>comparingByValue().reversed())
				.limit(10)
				.forEach(e -> {
					Map<String, Object> m = new LinkedHashMap<>();
					m.put("itemId", e.getKey());
					m.put("label", itemLabels.getOrDefault(e.getKey(), e.getKey()));
					m.put("spent", e.getValue());
					m.put("count", itemCounts.getOrDefault(e.getKey(), 0L));
					topItems.add(m);
				});

		List<Map<String, Object>> topBuyers = new ArrayList<>();
		buyerSpent.entrySet().stream()
				.sorted(Map.Entry.<String, Long>comparingByValue().reversed())
				.limit(10)
				.forEach(e -> {
					Map<String, Object> m = new LinkedHashMap<>();
					m.put("player", e.getKey());
					m.put("spent", e.getValue());
					m.put("count", buyerCounts.getOrDefault(e.getKey(), 0L));
					topBuyers.add(m);
				});

		return new PurchaseSummary(totalItems, totalSpent, totalTransactions, topItems, topBuyers);
	}
}