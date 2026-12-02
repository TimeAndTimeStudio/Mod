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

	private record Entry(long t, String group, long amount, boolean inflow) {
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
	private final ClaimMapConfig config;
	private final LongSupplier now;
	private final LongSupplier systemNet;

	public IncomeReport(Path dataDir, ClaimMapConfig config, LongSupplier now, LongSupplier systemNet) {
		this.ledger = dataDir.resolve("ledger.jsonl");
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
		groups.put("fee", new Group("fee", "ค่าธรรมเนียมประมูล"));
		groups.put("shop", new Group("shop", "ยอดขายร้านเซิร์ฟเวอร์"));
		groups.put("server", new Group("server", "ยอดขายของเซิร์ฟเวอร์"));
		groups.put("expense", new Group("expense", "รายจ่าย (รับซื้อ/แจก)"));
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
		labels.put("fee", "ค่าธรรมเนียมประมูล");
		labels.put("shop", "ยอดขายร้านเซิร์ฟเวอร์");
		labels.put("server", "ยอดขายของเซิร์ฟเวอร์");
		labels.put("expense", "รายจ่าย (รับซื้อ/แจก)");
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
			return new Entry(t, classify(reason), amount, inflow);
		} catch (RuntimeException e) {
			return null;
		}
	}

	private static String classify(String reason) {
		String base = reason == null ? "" : reason.split(":", 2)[0];
		return switch (base) {
			case "auction.fee", "auction.listfee", "market.fee" -> "fee";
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