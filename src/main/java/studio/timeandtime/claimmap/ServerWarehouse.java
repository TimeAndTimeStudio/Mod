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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Server warehouse: everything players sold to the server ({@code /sell}) is
 * stored here instead of being destroyed. Backed by append-only JSONL shards
 * {@code config/timesmp/market/warehouse-NNNN.jsonl}; when a shard reaches
 * {@code warehouseShardMaxEntries} (or the size guard) the next shard is
 * opened automatically, so the warehouse has no total cap.
 *
 * <p>Plain items (no extra components) are aggregated per {@code itemId}
 * (option A). Items with NBT/enchantments/damage are grouped per encoded JSON
 * so their real condition is preserved.
 *
 * <p>Event schema, one JSON object per line:
 * <pre>{"t":..., "op":"DEPOSIT|RESERVE|RELEASE", "itemId":"...",
 *       "label":"...", "count":N, "itemJson":"..."?, "source":"...",
 *       "fromName":"...", "ref":"...", "kind":"..."}</pre>
 *
 * <p>The store is thread-safe on its own lock (the HTTP read thread never
 * waits on {@link Market#LOCK}).
 */
public final class ServerWarehouse {
	/** One aggregated stock row shown on the web/tab. */
	public record Row(String key, String itemId, String label, String itemJson, long count,
	                  long lastT, String source, String fromName) {
	}

	public record Summary(long totalItems, int distinctItems, int shards) {
	}

	private record ReserveLine(String key, String itemId, String label, String itemJson, int count, String kind) {
	}

	private static final Gson GSON = new GsonBuilder().create();
	private static final long SHARD_MAX_BYTES = 64L * 1024L * 1024L;

	private final Path dir;
	private final boolean aggregatePlain;
	private final int shardMaxEntries;
	private final LongSupplier now;
	private final Object lock = new Object();

	private final Map<String, Row> stock = new LinkedHashMap<>();
	private final Map<String, LinkedHashMap<String, Long>> sellersByKey = new HashMap<>();
	private final Map<String, List<ReserveLine>> reservedByRef = new HashMap<>();
	private final Map<String, Long> totalsByItem = new HashMap<>();

	private int shardIndex = 1;
	private int shardEntries = 0;
	private int shardCount = 0;

	public ServerWarehouse(Path dir, ClaimMapConfig cfg, LongSupplier now) {
		this.dir = dir;
		this.aggregatePlain = cfg.warehouseAggregatePlain;
		this.shardMaxEntries = Math.max(1_000, cfg.warehouseShardMaxEntries);
		this.now = now;
		try {
			Files.createDirectories(dir);
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[timesmp] Could not create warehouse dir {}: {}", dir, e.getMessage());
		}
		load();
	}

	// ---- load ---------------------------------------------------------------

	private void load() {
		List<Path> files = shardFiles();
		shardCount = files.size();
		for (Path file : files) {
			int lines = 0;
			try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
				String line;
				while ((line = reader.readLine()) != null) {
					if (line.isBlank()) continue;
					lines++;
					apply(parse(line));
				}
			} catch (IOException e) {
				ClaimMap.LOGGER.warn("[timesmp] Could not read warehouse shard {}: {}", file.getFileName(), e.getMessage());
			}
			shardIndex = shardIndexOf(file, shardIndex);
			shardEntries = lines;
		}
		if (files.isEmpty()) {
			shardIndex = 1;
			shardEntries = 0;
		}
		ClaimMap.LOGGER.info("[timesmp] Warehouse loaded: {} item types, {} units across {} shard(s)",
				stock.size(), totalItems(), Math.max(1, shardCount));
	}

	private List<Path> shardFiles() {
		List<Path> out = new ArrayList<>();
		if (!Files.isDirectory(dir)) return out;
		try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "warehouse-*.jsonl")) {
			for (Path p : stream) {
				if (Files.isRegularFile(p)) out.add(p);
			}
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[timesmp] Could not list warehouse shards: {}", e.getMessage());
		}
		out.sort(Comparator.comparing(p -> p.getFileName().toString()));
		return out;
	}

	private static int shardIndexOf(Path file, int fallback) {
		String name = file.getFileName().toString();
		String digits = name.substring("warehouse-".length(), name.length() - ".jsonl".length());
		try {
			return Integer.parseInt(digits);
		} catch (RuntimeException e) {
			return fallback;
		}
	}

	// ---- mutations (called from the server thread; P4/P6) -------------------

	/**
	 * Adds a stack to the warehouse. @param itemJson encoded item JSON for
	 * non-plain items, or {@code null}/blank for plain items.
	 *
	 * <p>Package-private on purpose: the warehouse is fed only by player sales
	 * ({@link ShopManager#sell}/{@link ShopManager#sellFromSource}), so the
	 * in-game warehouse shop can never offer items that nobody sold. There is
	 * no admin/web endpoint that deposits stock.
	 */
	void depositStack(String itemJson, String itemId, int count, String label, String source, String fromName) {
		String id = PriceService.normalize(itemId);
		if (id.isEmpty() || count <= 0) return;
		String json = blankToNull(itemJson);
		long t = now.getAsLong();
		synchronized (lock) {
			String key = depositKey(id, json, t);
			JsonObject o = new JsonObject();
			o.addProperty("t", t);
			o.addProperty("op", "DEPOSIT");
			o.addProperty("itemId", id);
			o.addProperty("label", label == null || label.isBlank() ? id : label);
			o.addProperty("count", count);
			if (json != null) o.addProperty("itemJson", json);
			o.addProperty("source", source == null ? "" : source);
			o.addProperty("fromName", fromName == null ? "" : fromName);
			append(o);
			addStock(key, id, label, json, count, t, source, fromName);
		}
	}

	/**
	 * Reserves {@code qty} units of the plain stock of {@code itemId} for a
	 * listing/auction. Returns false (and changes nothing) when not enough.
	 */
	public boolean reserve(String rawItemId, int qty, String ref, String kind) {
		String id = PriceService.normalize(rawItemId);
		if (id.isEmpty() || qty <= 0 || ref == null || ref.isBlank()) return false;
		synchronized (lock) {
			List<Row> candidates = new ArrayList<>();
			for (Row r : stock.values()) {
				if (r.count() > 0 && r.itemId().equals(id) && blankToNull(r.itemJson()) == null) candidates.add(r);
			}
			candidates.sort(Comparator.comparingLong(Row::lastT));
			long available = 0;
			for (Row r : candidates) available += r.count();
			if (available < qty) return false;

			List<ReserveLine> lines = new ArrayList<>();
			int remaining = qty;
			long t = now.getAsLong();
			for (Row r : candidates) {
				if (remaining <= 0) break;
				int take = (int) Math.min(remaining, r.count());
				if (take <= 0) continue;
				JsonObject o = new JsonObject();
				o.addProperty("t", t);
				o.addProperty("op", "RESERVE");
				o.addProperty("itemId", r.itemId());
				o.addProperty("label", r.label());
				o.addProperty("count", take);
				o.addProperty("ref", ref);
				o.addProperty("kind", kind == null ? "" : kind);
				append(o);
				addStock(r.key(), r.itemId(), r.label(), blankToNull(r.itemJson()), -take, t,
						r.source(), r.fromName());
				lines.add(new ReserveLine(r.key(), r.itemId(), r.label(), blankToNull(r.itemJson()), take,
						kind == null ? "" : kind));
				remaining -= take;
			}
			reservedByRef.put(ref, lines);
			return true;
		}
	}

	/** Returns everything reserved under {@code ref} back to the warehouse. */
	public void release(String ref) {
		if (ref == null || ref.isBlank()) return;
		synchronized (lock) {
			List<ReserveLine> lines = reservedByRef.get(ref);
			if (lines == null || lines.isEmpty()) return;
			JsonObject o = new JsonObject();
			o.addProperty("t", now.getAsLong());
			o.addProperty("op", "RELEASE");
			o.addProperty("ref", ref);
			append(o);
			restore(lines);
			reservedByRef.remove(ref);
		}
	}

	/**
	 * Forgets a reservation whose stock was permanently consumed (sold/auctioned)
	 * without putting anything back.
	 */
	public void forget(String ref) {
		if (ref == null || ref.isBlank()) return;
		synchronized (lock) {
			reservedByRef.remove(ref);
		}
	}

	/**
	 * Reserves {@code qty} from one exact row (plain or NBT variant). Returns
	 * false and changes nothing when the row does not hold enough.
	 */
	public boolean reserveRow(String key, int qty, String ref, String kind) {
		if (key == null || key.isBlank() || qty <= 0 || ref == null || ref.isBlank()) return false;
		synchronized (lock) {
			Row r = stock.get(key);
			if (r == null || r.count() < qty) return false;
			long t = now.getAsLong();
			JsonObject o = new JsonObject();
			o.addProperty("t", t);
			o.addProperty("op", "RESERVE");
			o.addProperty("itemId", r.itemId());
			o.addProperty("label", r.label());
			o.addProperty("count", qty);
			o.addProperty("ref", ref);
			o.addProperty("kind", kind == null ? "" : kind);
			String json = blankToNull(r.itemJson());
			if (json != null) o.addProperty("itemJson", json);
			append(o);
			addStock(r.key(), r.itemId(), r.label(), json, -qty, t, r.source(), r.fromName());
			reservedByRef.computeIfAbsent(ref, k -> new ArrayList<>())
					.add(new ReserveLine(r.key(), r.itemId(), r.label(), json, qty, kind == null ? "" : kind));
			return true;
		}
	}

	/**
	 * The encoded item JSON to hand to a mailbox/auction for this row. Plain
	 * rows have no stored JSON, so a minimal {@code {"id":...}} is synthesized
	 * (the mailbox applies the real count separately).
	 */
	public static String deliveryJson(String itemId, String itemJson) {
		if (itemJson != null && !itemJson.isBlank()) return itemJson;
		return "{\"id\":\"" + itemId + "\",\"count\":1}";
	}

	private void restore(List<ReserveLine> lines) {
		long t = now.getAsLong();
		for (ReserveLine l : lines) {
			addStock(l.key(), l.itemId(), l.label(), l.itemJson(), l.count(), t, "release", "");
		}
	}

	// ---- reads --------------------------------------------------------------

	public List<Row> all() {
		synchronized (lock) {
			List<Row> out = new ArrayList<>();
			for (Row r : stock.values()) {
				if (r.count() > 0) out.add(r);
			}
			out.sort(Comparator.comparing(Row::itemId).thenComparing(Row::label));
			return out;
		}
	}

	public Row find(String key) {
		if (key == null) return null;
		synchronized (lock) {
			Row r = stock.get(key);
			return r == null || r.count() <= 0 ? null : r;
		}
	}

	/** Ordered map of active sellers (remaining count > 0) for a warehouse row key. */
	public Map<String, Long> sellersFor(String key) {
		if (key == null) return Map.of();
		synchronized (lock) {
			LinkedHashMap<String, Long> map = sellersByKey.get(key);
			if (map == null || map.isEmpty()) return Map.of();
			return new LinkedHashMap<>(map);
		}
	}

	public Map<String, Long> totalsByItem() {
		synchronized (lock) {
			Map<String, Long> out = new HashMap<>();
			for (Map.Entry<String, Long> e : totalsByItem.entrySet()) {
				if (e.getValue() > 0) out.put(e.getKey(), e.getValue());
			}
			return out;
		}
	}

	public long totalItems() {
		synchronized (lock) {
			long total = 0;
			for (Row r : stock.values()) total += Math.max(0, r.count());
			return total;
		}
	}

	public Summary summary() {
		synchronized (lock) {
			int distinct = 0;
			long total = 0;
			List<String> ids = new ArrayList<>();
			for (Row r : stock.values()) {
				if (r.count() <= 0) continue;
				total += r.count();
				if (!ids.contains(r.itemId())) ids.add(r.itemId());
			}
			distinct = ids.size();
			return new Summary(total, distinct, Math.max(1, shardCount));
		}
	}

	public int shards() {
		synchronized (lock) {
			return Math.max(1, shardCount);
		}
	}

	// ---- internals ----------------------------------------------------------

	private String depositKey(String itemId, String itemJson, long t) {
		if (itemJson == null) {
			return aggregatePlain ? itemId : itemId + "#plain-" + t;
		}
		return keyForJson(itemId, itemJson);
	}

	/** Stable key for a non-plain item row; the encoded JSON is kept in memory. */
	public static String keyForJson(String itemId, String itemJson) {
		if (itemJson == null || itemJson.isBlank()) return itemId;
		return itemId + "#" + Integer.toHexString(itemJson.hashCode());
	}

	private void addStock(String key, String itemId, String label, String itemJson, int delta,
	                      long t, String source, String fromName) {
		Row cur = stock.get(key);
		long base = cur == null ? 0 : cur.count();
		long next = Math.max(0, base + delta);
		String lbl = cur != null && (label == null || label.isBlank()) ? cur.label() : label;
		if (lbl == null || lbl.isBlank()) lbl = itemId;
		String json = cur != null && itemJson == null ? cur.itemJson() : itemJson;
		Row row = new Row(key, itemId, lbl, json, next, t,
				source == null || source.isBlank() ? (cur == null ? "" : cur.source()) : source,
				fromName == null || fromName.isBlank() ? (cur == null ? "" : cur.fromName()) : fromName);
		if (next <= 0) {
			stock.remove(key);
			sellersByKey.remove(key);
		} else {
			stock.put(key, row);
			if (delta > 0) {
				if (fromName != null && !fromName.isBlank()) {
					sellersByKey.computeIfAbsent(key, k -> new LinkedHashMap<>())
							.merge(fromName, (long) delta, Long::sum);
				}
			} else if (delta < 0) {
				LinkedHashMap<String, Long> sellers = sellersByKey.get(key);
				if (sellers != null && !sellers.isEmpty()) {
					long rem = -delta;
					var it = sellers.entrySet().iterator();
					while (rem > 0 && it.hasNext()) {
						var e = it.next();
						long have = e.getValue();
						if (have <= rem) {
							rem -= have;
							it.remove();
						} else {
							e.setValue(have - rem);
							rem = 0;
						}
					}
					if (sellers.isEmpty()) sellersByKey.remove(key);
				}
			}
		}
		long total = Math.max(0, totalsByItem.getOrDefault(itemId, 0L) + delta);
		if (total <= 0) totalsByItem.remove(itemId);
		else totalsByItem.put(itemId, total);
	}

	private void apply(JsonObject o) {
		if (o == null) return;
		String op = o.has("op") ? o.get("op").getAsString() : "";
		String itemId = PriceService.normalize(o.has("itemId") ? o.get("itemId").getAsString() : "");
		String label = o.has("label") ? o.get("label").getAsString() : itemId;
		String json = o.has("itemJson") ? blankToNull(o.get("itemJson").getAsString()) : null;
		int count = o.has("count") ? o.get("count").getAsInt() : 0;
		long t = o.has("t") ? o.get("t").getAsLong() : 0L;
		String ref = o.has("ref") ? o.get("ref").getAsString() : "";
		String source = o.has("source") ? o.get("source").getAsString() : "";
		String fromName = o.has("fromName") ? o.get("fromName").getAsString() : "";
		String kind = o.has("kind") ? o.get("kind").getAsString() : "";
		if (itemId.isEmpty()) {
			if ("RELEASE".equals(op)) {
				List<ReserveLine> lines = reservedByRef.remove(ref);
				if (lines != null) restore(lines);
			}
			return;
		}
		String key = json == null ? itemId : keyForJson(itemId, json);
		switch (op) {
			case "DEPOSIT" -> {
				if (count > 0) addStock(key, itemId, label, json, count, t, source, fromName);
			}
			case "RESERVE" -> {
				if (count > 0) {
					addStock(key, itemId, label, json, -count, t, source, fromName);
					reservedByRef.computeIfAbsent(ref, k -> new ArrayList<>())
							.add(new ReserveLine(key, itemId, label, json, count, kind));
				}
			}
			case "RELEASE" -> {
				List<ReserveLine> lines = reservedByRef.remove(ref);
				if (lines != null) restore(lines);
			}
			default -> {
			}
		}
	}

	private void append(JsonObject o) {
		try {
			Files.createDirectories(dir);
			Path file = currentShard();
			long size = Files.exists(file) ? Files.size(file) : 0L;
			if (shardEntries >= shardMaxEntries || size >= SHARD_MAX_BYTES) {
				shardIndex++;
				shardEntries = 0;
				shardCount++;
				file = currentShard();
			}
			Files.writeString(file, GSON.toJson(o) + "\n", StandardCharsets.UTF_8,
					StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE);
			shardEntries++;
			if (shardCount == 0) shardCount = 1;
		} catch (IOException e) {
			ClaimMap.LOGGER.error("[timesmp] Could not append to warehouse", e);
		}
	}

	private Path currentShard() {
		return dir.resolve(String.format(Locale.ROOT, "warehouse-%04d.jsonl", shardIndex));
	}

	private static JsonObject parse(String line) {
		try {
			return JsonParser.parseString(line).getAsJsonObject();
		} catch (RuntimeException e) {
			return null;
		}
	}

	private static String blankToNull(String s) {
		return s == null || s.isBlank() ? null : s;
	}
}