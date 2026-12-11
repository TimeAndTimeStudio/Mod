package studio.timeandtime.claimmap.status;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import studio.timeandtime.claimmap.ClaimMap;
import studio.timeandtime.claimmap.ClaimMapConfig;
import studio.timeandtime.claimmap.Money;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.LongSupplier;

/**
 * Server income report: reads {@code ledger.jsonl} and groups every movement
 * that touches {@code SYSTEM} into fee / shop / server-sale / expense / other.
 * A category with no movement in the selected range is left out of the JSON and
 * CSV, so the dashboard lists only the ones the server actually used.
 *
 * <p>Sign convention: money <em>into</em> SYSTEM is positive, money
 * <em>out of</em> SYSTEM is negative, so the report's net equals the economy's
 * {@code systemNet()} for the same set of rows.
 *
 * <p>Runs on HTTP threads and never touches live Minecraft state.
 */
public final class IncomeReport {
	private static final DateTimeFormatter CSV_TIME =
			DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

	private record Entry(long t, String group, String source, String ref, long amount, boolean inflow) {
	}

	/** Buyer-side detail of the sale that produced a fee, matched by ledger {@code ref}. */
	private record SaleInfo(String itemId, String label, int count, long spent, String buyer, String seller) {
	}

	private static final class Group {
		final String key;
		final String label;
		long inflow;
		long outflow;
		long count;

		Group(String key, String label) {
			this.key = key;
			this.label = label;
		}

		long net() {
			return inflow - outflow;
		}
	}

	private final Path ledger;
	private final Path purchases;
	private final ClaimMapConfig config;
	private final LongSupplier now;
	private final LongSupplier systemNet;

	public IncomeReport(Path dataDir, ClaimMapConfig config, LongSupplier now, LongSupplier systemNet) {
		this.ledger = dataDir.resolve("ledger.jsonl");
		this.purchases = dataDir.resolve("purchases.jsonl");
		this.config = config;
		this.now = now;
		this.systemNet = systemNet;
	}

	public String json(String rangeRaw) {
		String range = safeRange(rangeRaw);
		long to = now.getAsLong();
		List<Entry> entries = read(rangeStart(range, to), to);
		long from = anchorFrom(range, rangeStart(range, to), entries);
		int stepSec = step(range, from, to);
		long bucketMs = stepSec * 1000L;

		Map<String, Group> groups = new LinkedHashMap<>();
		groups.put("fee", new Group("fee", "ค่าธรรมเนียม (ทุกประเภท)"));
		groups.put("shop", new Group("shop", "ยอดขายร้านเซิร์ฟเวอร์"));
		groups.put("server", new Group("server", "ยอดขายของเซิร์ฟเวอร์"));
		groups.put("expense", new Group("expense", "รายจ่าย (รับซื้อ)"));
		groups.put("other", new Group("other", "อื่น ๆ"));

		Map<String, TreeMap<Long, long[]>> series = new LinkedHashMap<>();
		for (String k : groups.keySet()) series.put(k, new TreeMap<>());
		TreeMap<Long, long[]> total = new TreeMap<>();

		for (Entry e : entries) {
			Group g = groups.get(e.group);
			if (e.inflow) g.inflow += e.amount;
			else g.outflow += e.amount;
			g.count++;

			long b = bucketOf(e.t, bucketMs);
			long[] cell = series.get(e.group).computeIfAbsent(b, k -> new long[2]);
			if (e.inflow) cell[0] += e.amount;
			else cell[1] += e.amount;

			long[] tot = total.computeIfAbsent(b, k -> new long[2]);
			if (e.inflow) tot[0] += e.amount;
			else tot[1] += e.amount;
		}

		JsonObject root = new JsonObject();
		root.addProperty("range", range);
		root.addProperty("from", from);
		root.addProperty("to", to);
		root.addProperty("stepSec", stepSec);
		root.addProperty("currency", config.currencyName);
		root.addProperty("systemNet", round2(Money.toEria(systemNet.getAsLong())));

		long inflow = 0, outflow = 0, tx = 0;
		JsonArray groupArr = new JsonArray();
		for (Group g : groups.values()) {
			inflow += g.inflow;
			outflow += g.outflow;
			tx += g.count;
			// Categories with no movement in this range are not listed: the dashboard's
			// "แยกตามหมวด" table shows only the categories the server actually used.
			if (g.count == 0) continue;
			JsonObject o = new JsonObject();
			o.addProperty("key", g.key);
			o.addProperty("label", g.label);
			o.addProperty("inflow", round2(Money.toEria(g.inflow)));
			o.addProperty("outflow", round2(Money.toEria(g.outflow)));
			o.addProperty("net", round2(Money.toEria(g.net())));
			o.addProperty("count", g.count);
			groupArr.add(o);
		}
		root.add("groups", groupArr);

		JsonObject summary = new JsonObject();
		summary.addProperty("inflow", round2(Money.toEria(inflow)));
		summary.addProperty("outflow", round2(Money.toEria(outflow)));
		summary.addProperty("net", round2(Money.toEria(inflow - outflow)));
		summary.addProperty("transactions", tx);
		root.add("summary", summary);

		JsonArray ts = new JsonArray();
		JsonArray in = new JsonArray();
		JsonArray out = new JsonArray();
		JsonArray net = new JsonArray();
		for (Map.Entry<Long, long[]> e : total.entrySet()) {
			ts.add(e.getKey());
			in.add(round2(Money.toEria(e.getValue()[0])));
			out.add(round2(Money.toEria(e.getValue()[1])));
			net.add(round2(Money.toEria(e.getValue()[0] - e.getValue()[1])));
		}
		root.add("t", ts);
		root.add("inflow", in);
		root.add("outflow", out);
		root.add("net", net);
		JsonObject seriesObj = new JsonObject();
		for (Map.Entry<String, TreeMap<Long, long[]>> e : series.entrySet()) {
			if (groups.get(e.getKey()).count == 0) continue;
			JsonArray arr = new JsonArray();
			for (Long b : total.keySet()) {
				long[] v = e.getValue().get(b);
				arr.add(v == null ? 0.0 : round2(Money.toEria(v[0] - v[1])));
			}
			seriesObj.add(e.getKey(), arr);
		}
		root.add("series", seriesObj);
		return root.toString();
	}

	public String csv(String rangeRaw) {
		String range = safeRange(rangeRaw);
		long to = now.getAsLong();
		List<Entry> entries = read(rangeStart(range, to), to);
		long from = anchorFrom(range, rangeStart(range, to), entries);
		int stepSec = step(range, from, to);
		long bucketMs = stepSec * 1000L;

		Map<String, Map<Long, long[]>> buckets = new LinkedHashMap<>();
		for (Entry e : entries) {
			long b = bucketOf(e.t, bucketMs);
			long[] cell = buckets.computeIfAbsent(e.group, k -> new TreeMap<>())
					.computeIfAbsent(b, k -> new long[3]);
			if (e.inflow) cell[0] += e.amount;
			else cell[1] += e.amount;
			cell[2]++;
		}

		Map<String, String> labels = new LinkedHashMap<>();
		labels.put("fee", "ค่าธรรมเนียม (ทุกประเภท)");
		labels.put("shop", "ยอดขายร้านเซิร์ฟเวอร์");
		labels.put("server", "ยอดขายของเซิร์ฟเวอร์");
		labels.put("expense", "รายจ่าย (รับซื้อ)");
		labels.put("other", "อื่น ๆ");

		StringBuilder out = new StringBuilder(256);
		out.append("time,group,label,inflow,outflow,net,transactions\n");
		for (Map.Entry<String, Map<Long, long[]>> g : buckets.entrySet()) {
			for (Map.Entry<Long, long[]> b : g.getValue().entrySet()) {
				long[] v = b.getValue();
				out.append(CSV_TIME.format(Instant.ofEpochMilli(b.getKey()))).append(',')
						.append(g.getKey()).append(',')
						.append(csvCell(labels.getOrDefault(g.getKey(), g.getKey()))).append(',')
						.append(money(v[0])).append(',')
						.append(money(v[1])).append(',')
						.append(money(v[0] - v[1])).append(',')
						.append(v[2]).append('\n');
			}
		}
		return out.toString();
	}

	// ---- fee breakdown (ค่าธรรมเนียม) --------------------------------------

	/** Accumulated fee rows, grouped by their ledger reason (auction/market). */
	private static final class FeeReport {
		String range;
		long from;
		long to;
		int stepSec;
		final Map<String, Group> sources = new LinkedHashMap<>();
		final TreeMap<Long, long[]> timeline = new TreeMap<>();
		final List<Entry> entries = new ArrayList<>();
		final Map<String, SaleInfo> sales = new LinkedHashMap<>();
		long totalInflow;
		long totalNet;
		long transactions;
	}

	private FeeReport feeReport(String rangeRaw) {
		FeeReport r = new FeeReport();
		r.range = safeRange(rangeRaw);
		long nowMs = now.getAsLong();
		long fromMs = rangeStart(r.range, nowMs);
		List<Entry> all = read(fromMs, nowMs);
		r.to = nowMs;
		r.from = anchorFrom(r.range, fromMs, all);
		r.stepSec = step(r.range, r.from, r.to);
		long bucketMs = r.stepSec * 1000L;
		r.sales.putAll(readSales(fromMs, nowMs));

		for (String key : List.of("auction.fee", "market.fee")) {
			r.sources.put(key, new Group(key, feeLabel(key)));
		}
		for (Entry e : all) {
			if (!"fee".equals(e.group)) continue;
			Group g = r.sources.computeIfAbsent(e.source, k -> new Group(k, feeLabel(k)));
			if (e.inflow) g.inflow += e.amount;
			else g.outflow += e.amount;
			g.count++;
			r.entries.add(e);
			r.transactions++;
			if (e.inflow) {
				r.totalInflow += e.amount;
				r.totalNet += e.amount;
				long b = bucketOf(e.t, bucketMs);
				r.timeline.computeIfAbsent(b, k -> new long[1])[0] += e.amount;
			} else {
				r.totalNet -= e.amount;
			}
		}
		return r;
	}

	/** {@code /api/fees}: where the fee income came from and how much, per source. */
	public String feesJson(String rangeRaw) {
		FeeReport r = feeReport(rangeRaw);
		JsonObject root = new JsonObject();
		root.addProperty("range", r.range);
		root.addProperty("from", r.from);
		root.addProperty("to", r.to);
		root.addProperty("stepSec", r.stepSec);
		root.addProperty("currency", config.currencyName);
		root.addProperty("total", round2(Money.toEria(r.totalNet)));
		root.addProperty("transactions", r.transactions);

		JsonArray sources = new JsonArray();
		for (Group g : r.sources.values()) {
			JsonObject o = new JsonObject();
			o.addProperty("key", g.key);
			o.addProperty("label", g.label);
			o.addProperty("percent", feePercent(g.key));
			o.addProperty("amount", round2(Money.toEria(g.net())));
			o.addProperty("count", g.count);
			o.addProperty("share", r.totalInflow <= 0 ? 0.0
					: round2(Money.toEria(g.inflow) * 100.0 / Money.toEria(r.totalInflow)));
			sources.add(o);
		}
		root.add("sources", sources);

		JsonArray ts = new JsonArray();
		JsonArray amounts = new JsonArray();
		for (Map.Entry<Long, long[]> e : r.timeline.entrySet()) {
			ts.add(e.getKey());
			amounts.add(round2(Money.toEria(e.getValue()[0])));
		}
		root.add("t", ts);
		root.add("amount", amounts);

		JsonArray recent = new JsonArray();
		r.entries.sort(Comparator.comparingLong(Entry::t).reversed());
		for (Entry e : r.entries) {
			if (recent.size() >= 100) break;
			JsonObject o = new JsonObject();
			o.addProperty("t", e.t);
			o.addProperty("source", e.source);
			o.addProperty("label", feeLabel(e.source));
			o.addProperty("amount", round2(Money.toEria(e.amount)));
			if (!e.ref.isBlank()) o.addProperty("ref", e.ref);
			SaleInfo s = e.ref.isBlank() ? null : r.sales.get(e.ref);
			if (s != null) addSale(o, s);
			recent.add(o);
		}
		root.add("recent", recent);

		// Per-item breakdown: which sale produced the fee and for how much.
		Map<String, long[]> byItem = new LinkedHashMap<>();
		for (Entry e : r.entries) {
			if (!e.inflow) continue;
			SaleInfo s = e.ref.isBlank() ? null : r.sales.get(e.ref);
			String itemId = s == null ? "" : s.itemId();
			String label = s == null ? "" : s.label();
			long[] agg = byItem.computeIfAbsent(e.source + "|" + itemId + "|" + label, k -> new long[4]);
			agg[0] += e.amount;                       // fee
			if (s != null) {
				agg[1] += s.spent();                  // gross sale amount
				agg[2] += s.count();                  // items sold
			}
			agg[3]++;                                  // transactions
		}
		JsonArray breakdown = new JsonArray();
		for (Map.Entry<String, long[]> en : byItem.entrySet()) {
			String[] parts = en.getKey().split("\\|", 3);
			long[] v = en.getValue();
			String itemId = parts.length > 1 ? parts[1] : "";
			String item = parts.length > 2 && !parts[2].isBlank() ? parts[2]
					: (itemId.isBlank() ? "ไม่ทราบรายการ" : itemId);
			JsonObject o = new JsonObject();
			o.addProperty("source", parts[0]);
			o.addProperty("label", feeLabel(parts[0]));
			o.addProperty("itemId", itemId);
			o.addProperty("item", item);
			o.addProperty("fee", round2(Money.toEria(v[0])));
			o.addProperty("saleAmount", round2(Money.toEria(v[1])));
			o.addProperty("items", v[2]);
			o.addProperty("count", v[3]);
			breakdown.add(o);
		}
		root.add("breakdown", breakdown);
		return root.toString();
	}

	private static void addSale(JsonObject o, SaleInfo s) {
		if (s.itemId() != null && !s.itemId().isBlank()) o.addProperty("itemId", s.itemId());
		if (s.label() != null && !s.label().isBlank()) o.addProperty("item", s.label());
		if (s.buyer() != null && !s.buyer().isBlank()) o.addProperty("buyer", s.buyer());
		if (s.seller() != null && !s.seller().isBlank()) o.addProperty("seller", s.seller());
		o.addProperty("count", s.count());
		o.addProperty("saleAmount", round2(Money.toEria(s.spent())));
	}

	/** {@code /api/fees.csv}: the per-source fee totals for the selected range. */
	public String feesCsv(String rangeRaw) {
		FeeReport r = feeReport(rangeRaw);
		StringBuilder out = new StringBuilder(256);
		out.append("source,label,percent,amount,count,share\n");
		for (Group g : r.sources.values()) {
			double amount = Money.toEria(g.net());
			double share = r.totalInflow <= 0 ? 0.0
					: Money.toEria(g.inflow) * 100.0 / Money.toEria(r.totalInflow);
			out.append(csvCell(g.key)).append(',')
					.append(csvCell(g.label)).append(',')
					.append(feePercent(g.key)).append(',')
					.append(String.format(Locale.ROOT, "%.2f", amount)).append(',')
					.append(g.count).append(',')
					.append(String.format(Locale.ROOT, "%.2f", share)).append('\n');
		}
		return out.toString();
	}

	private static String feeLabel(String key) {
		return switch (key) {
			case "auction.fee" -> "ค่าธรรมเนียมขายประมูล";
			case "market.fee" -> "ค่าธรรมเนียมตลาดผู้เล่น";
			default -> key == null || key.isBlank() ? "อื่น ๆ" : key;
		};
	}

	private int feePercent(String key) {
		return switch (key) {
			case "auction.fee" -> config.auctionFeePercent;
			case "market.fee" -> config.marketFeePercent;
			default -> 0;
		};
	}

	// ---- ledger scan --------------------------------------------------------

	private List<Entry> read(long fromMs, long toMs) {
		List<Entry> out = new ArrayList<>();
		if (!Files.exists(ledger)) return out;
		int cap = Math.max(1, config.statusSalesMaxScan);
		Deque<String> recent = new ArrayDeque<>();
		try (BufferedReader reader = Files.newBufferedReader(ledger, StandardCharsets.UTF_8)) {
			String line;
			while ((line = reader.readLine()) != null) {
				String trimmed = line.trim();
				if (trimmed.isEmpty()) continue;
				recent.addLast(trimmed);
				if (recent.size() > cap) recent.removeFirst();
			}
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[status] Could not read ledger.jsonl: {}", e.getMessage());
			return out;
		}
		for (String line : recent) {
			Entry e = parse(line);
			if (e == null) continue;
			if (e.t < fromMs || e.t > toMs) continue;
			out.add(e);
		}
		return out;
	}

	/**
	 * Reads {@code purchases.jsonl} and indexes the buyer-side sale detail by its
	 * {@code ref}, so a fee row can name the item that was sold and its price.
	 */
	private Map<String, SaleInfo> readSales(long fromMs, long toMs) {
		Map<String, SaleInfo> out = new LinkedHashMap<>();
		if (!Files.exists(purchases)) return out;
		try (BufferedReader reader = Files.newBufferedReader(purchases, StandardCharsets.UTF_8)) {
			String line;
			while ((line = reader.readLine()) != null) {
				String trimmed = line.trim();
				if (trimmed.isEmpty()) continue;
				try {
					JsonObject o = JsonParser.parseString(trimmed).getAsJsonObject();
					String ref = o.has("ref") ? o.get("ref").getAsString() : "";
					if (ref.isEmpty() || out.containsKey(ref)) continue;
					long t = o.has("t") ? o.get("t").getAsLong() : 0L;
					if (t < fromMs || t > toMs) continue;
					String itemId = o.has("itemId") ? o.get("itemId").getAsString() : "";
					String label = o.has("label") ? o.get("label").getAsString() : itemId;
					String buyer = o.has("buyer") ? o.get("buyer").getAsString() : "";
					String seller = o.has("seller") ? o.get("seller").getAsString() : "";
					int count = o.has("count") ? o.get("count").getAsInt() : 0;
					long spent = o.has("spent") ? o.get("spent").getAsLong() : 0L;
					long scale = o.has("scale") ? o.get("scale").getAsLong() : 1L;
					if (scale != Money.SCALE && scale > 0) {
						try {
							spent = Math.multiplyExact(spent, (long) Money.SCALE) / scale;
						} catch (ArithmeticException ignored) {
							// keep the raw value when it cannot be rescaled
						}
					}
					out.put(ref, new SaleInfo(itemId, label, count, spent, buyer, seller));
				} catch (RuntimeException ignored) {
				}
			}
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[status] Could not read purchases.jsonl: {}", e.getMessage());
		}
		return out;
	}

	private static Entry parse(String line) {
		try {
			JsonObject o = JsonParser.parseString(line).getAsJsonObject();
			String from = o.has("from") ? o.get("from").getAsString() : "";
			String to = o.has("to") ? o.get("to").getAsString() : "";
			boolean inflow = "SYSTEM".equals(to);
			boolean outflow = "SYSTEM".equals(from);
			if (inflow == outflow) return null; // does not touch SYSTEM (or touches both)
			long amount = o.has("amount") ? o.get("amount").getAsLong() : 0L;
			if (amount <= 0) return null;
			long t = o.has("t") ? o.get("t").getAsLong() : 0L;
			String reason = o.has("reason") ? o.get("reason").getAsString() : "";
			String ref = o.has("ref") ? o.get("ref").getAsString() : "";
			return new Entry(t, classify(reason), baseReason(reason), ref, amount, inflow);
		} catch (RuntimeException e) {
			return null;
		}
	}

	private static String baseReason(String reason) {
		return reason == null ? "" : reason.split(":", 2)[0];
	}

	private static String classify(String reason) {
		String base = baseReason(reason);
		return switch (base) {
			case "auction.fee", "market.fee" -> "fee";
			case "shop.buy" -> "shop";
			case "auction.server_sale", "market.server_sale" -> "server";
			case "shop.sell", "admin.give", "signup" -> "expense";
			default -> "other";
		};
	}

	// ---- helpers ------------------------------------------------------------

	private static String safeRange(String raw) {
		if (raw == null) return "24h";
		return switch (raw) {
			case "1h", "6h", "24h", "7d", "30d", "all" -> raw;
			default -> "24h";
		};
	}

	private static long anchorFrom(String range, long from, List<Entry> entries) {
		if (!"all".equals(range) || entries.isEmpty()) return from;
		long min = Long.MAX_VALUE;
		for (Entry e : entries) min = Math.min(min, e.t);
		return min == Long.MAX_VALUE ? from : min;
	}

	private static long rangeStart(String range, long now) {
		return switch (range) {
			case "1h" -> now - 3_600_000L;
			case "6h" -> now - 6L * 3_600_000L;
			case "7d" -> now - 7L * 86_400_000L;
			case "30d" -> now - 30L * 86_400_000L;
			case "all" -> 0L;
			default -> now - 86_400_000L;
		};
	}

	private static int step(String range, long from, long to) {
		int step = switch (range) {
			case "1h" -> 60;
			case "6h" -> 300;
			case "7d" -> 3600;
			case "30d" -> 10000;
			case "all" -> 86400;
			default -> 900;
		};
		long rangeMs = Math.max(1L, to - from);
		int minStep = (int) Math.ceil(rangeMs / 400_000.0);
		return Math.max(step, Math.max(10, minStep));
	}

	private static long bucketOf(long t, long bucketMs) {
		return bucketMs <= 0 ? t : (t / bucketMs) * bucketMs;
	}

	private static double round2(double v) {
		return Math.round(v * 100.0) / 100.0;
	}

	private static String money(long minorUnits) {
		return String.format(Locale.ROOT, "%.2f", Money.toEria(minorUnits));
	}

	private static String csvCell(String value) {
		String v = value == null ? "" : value;
		if (v.indexOf(',') < 0 && v.indexOf('"') < 0 && v.indexOf('\n') < 0 && v.indexOf('\r') < 0) return v;
		return '"' + v.replace("\"", "\"\"") + '"';
	}
}