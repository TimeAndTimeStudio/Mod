package studio.timeandtime.claimmap.status;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import studio.timeandtime.claimmap.Acct;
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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Per-player balance history chart and accounting ledger (สมุดบัญชีผู้เล่น).
 *
 * <p>Replays {@code ledger.jsonl} from sequence 1 so every transaction carries
 * exact {@code balanceBefore}, {@code delta} (+/-), and {@code balanceAfter}.
 * Enriches item names/counts from {@code purchases.jsonl} and {@code sales.jsonl}.
 *
 * <p>Runs on HTTP threads and never touches live Minecraft state.
 */
public final class PlayerLedgerReport {
	private static final DateTimeFormatter CSV_TIME =
			DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
	private static final int MAX_LIMIT = 1_000;
	private static final int MAX_COMPARE_PLAYERS = 8;
	private static final int MAX_CHART_POINTS = 180;

	private record PurchaseInfo(String itemId, String label, int count, long spent, String buyer, String seller) {
	}

	private record SaleInfo(long t, String itemId, String label, int count, long earned) {
	}

	private record LedgerRow(
			long seq,
			long t,
			UUID playerUuid,
			String playerName,
			boolean inflow,
			String category,
			String detail,
			String counterparty,
			long delta,
			long balanceBefore,
			long balanceAfter,
			String reason,
			String ref
	) {
	}

	private static final class PlayerSummary {
		final UUID uuid;
		final String name;
		long currentBalance;
		long periodInflow;
		long periodOutflow;
		int periodTx;
		int totalTx;

		PlayerSummary(UUID uuid, String name) {
			this.uuid = uuid;
			this.name = name;
		}
	}

	private final Path ledgerFile;
	private final Path purchasesFile;
	private final Path salesFile;
	private final Path accountsFile;
	private final ClaimMapConfig config;
	private final LongSupplier now;
	private final Function<UUID, String> nameLookup;

	public PlayerLedgerReport(Path dataDir, ClaimMapConfig config, LongSupplier now,
	                          Function<UUID, String> nameLookup) {
		this.ledgerFile = dataDir.resolve("ledger.jsonl");
		this.purchasesFile = dataDir.resolve("purchases.jsonl");
		this.salesFile = dataDir.resolve("sales.jsonl");
		this.accountsFile = dataDir.resolve("accounts.json");
		this.config = config;
		this.now = now;
		this.nameLookup = nameLookup;
	}

	public String json(Map<String, String> query) {
		String range = safeRange(query.get("range"));
		String playerFilter = query.get("player") == null ? "" : query.get("player").trim();
		String typeFilter = query.get("type") == null ? "" : query.get("type").trim().toLowerCase(Locale.ROOT);
		int limit = clampInt(query.get("limit"), 200, 1, MAX_LIMIT);

		long toMs = now.getAsLong();
		long fromMs = rangeStart(range, toMs);

		Snapshot snap = buildSnapshot(fromMs, toMs);
		UUID selectedUuid = resolveSelectedPlayer(playerFilter, snap.players);

		List<LedgerRow> filtered = new ArrayList<>();
		long periodIn = 0;
		long periodOut = 0;
		for (LedgerRow r : snap.allRows) {
			if (r.t < fromMs || r.t > toMs) continue;
			if (selectedUuid != null && !selectedUuid.equals(r.playerUuid)) continue;
			if ("in".equals(typeFilter) && !r.inflow) continue;
			if ("out".equals(typeFilter) && r.inflow) continue;
			filtered.add(r);
			if (r.inflow) periodIn += r.delta;
			else periodOut += -r.delta;
		}

		JsonObject root = new JsonObject();
		root.addProperty("range", range);
		root.addProperty("from", fromMs);
		root.addProperty("to", toMs);
		root.addProperty("currency", config.currencyName);
		root.addProperty("selectedPlayer", selectedUuid == null ? "" : selectedUuid.toString());
		root.addProperty("selectedName", selectedUuid == null ? "ผู้เล่นทั้งหมด"
				: snap.players.get(selectedUuid).name);

		// All players list sorted by current balance desc
		List<PlayerSummary> sortedPlayers = new ArrayList<>(snap.players.values());
		sortedPlayers.sort(Comparator.comparingLong((PlayerSummary p) -> p.currentBalance).reversed()
				.thenComparing(p -> p.name, String.CASE_INSENSITIVE_ORDER));

		long totalBalance = 0;
		JsonArray playersArr = new JsonArray();
		for (PlayerSummary p : sortedPlayers) {
			totalBalance += p.currentBalance;
			JsonObject po = new JsonObject();
			po.addProperty("uuid", p.uuid.toString());
			po.addProperty("name", p.name);
			po.addProperty("balance", round2(Money.toEria(p.currentBalance)));
			po.addProperty("periodInflow", round2(Money.toEria(p.periodInflow)));
			po.addProperty("periodOutflow", round2(Money.toEria(p.periodOutflow)));
			po.addProperty("periodNet", round2(Money.toEria(p.periodInflow - p.periodOutflow)));
			po.addProperty("periodTx", p.periodTx);
			po.addProperty("totalTx", p.totalTx);
			playersArr.add(po);
		}
		root.add("players", playersArr);

		JsonObject summary = new JsonObject();
		long currentBal = selectedUuid == null
				? totalBalance
				: snap.players.get(selectedUuid).currentBalance;
		summary.addProperty("currentBalance", round2(Money.toEria(currentBal)));
		summary.addProperty("inflow", round2(Money.toEria(periodIn)));
		summary.addProperty("outflow", round2(Money.toEria(periodOut)));
		summary.addProperty("net", round2(Money.toEria(periodIn - periodOut)));
		summary.addProperty("transactions", filtered.size());
		root.add("summary", summary);

		// Balance history chart
		root.add("chart", buildChart(snap, sortedPlayers, selectedUuid, range, fromMs, toMs));

		// Ledger entries (newest first)
		JsonArray entriesArr = new JsonArray();
		int startIdx = Math.max(0, filtered.size() - limit);
		for (int i = filtered.size() - 1; i >= startIdx; i--) {
			LedgerRow r = filtered.get(i);
			JsonObject o = new JsonObject();
			o.addProperty("seq", r.seq);
			o.addProperty("t", r.t);
			o.addProperty("uuid", r.playerUuid.toString());
			o.addProperty("player", r.playerName);
			o.addProperty("type", r.inflow ? "in" : "out");
			o.addProperty("category", r.category);
			o.addProperty("detail", r.detail);
			o.addProperty("counterparty", r.counterparty);
			o.addProperty("delta", round2(Money.toEria(r.delta)));
			o.addProperty("balanceBefore", round2(Money.toEria(r.balanceBefore)));
			o.addProperty("balanceAfter", round2(Money.toEria(r.balanceAfter)));
			entriesArr.add(o);
		}
		root.add("entries", entriesArr);
		return root.toString();
	}

	public String csv(Map<String, String> query) {
		String range = safeRange(query.get("range"));
		String playerFilter = query.get("player") == null ? "" : query.get("player").trim();
		String typeFilter = query.get("type") == null ? "" : query.get("type").trim().toLowerCase(Locale.ROOT);
		long toMs = now.getAsLong();
		long fromMs = rangeStart(range, toMs);

		Snapshot snap = buildSnapshot(fromMs, toMs);
		UUID selectedUuid = resolveSelectedPlayer(playerFilter, snap.players);

		StringBuilder out = new StringBuilder(512);
		out.append("seq,time,player,type,category,detail,counterparty,delta,balance_before,balance_after\n");
		for (int i = snap.allRows.size() - 1; i >= 0; i--) {
			LedgerRow r = snap.allRows.get(i);
			if (r.t < fromMs || r.t > toMs) continue;
			if (selectedUuid != null && !selectedUuid.equals(r.playerUuid)) continue;
			if ("in".equals(typeFilter) && !r.inflow) continue;
			if ("out".equals(typeFilter) && r.inflow) continue;
			out.append(r.seq).append(',')
					.append(CSV_TIME.format(Instant.ofEpochMilli(r.t))).append(',')
					.append(csvCell(r.playerName)).append(',')
					.append(r.inflow ? "IN" : "OUT").append(',')
					.append(csvCell(r.category)).append(',')
					.append(csvCell(r.detail)).append(',')
					.append(csvCell(r.counterparty)).append(',')
					.append(moneyStr(r.delta)).append(',')
					.append(moneyStr(r.balanceBefore)).append(',')
					.append(moneyStr(r.balanceAfter)).append('\n');
		}
		return out.toString();
	}

	// ---- snapshot & chart building -----------------------------------------

	private record Snapshot(
			List<LedgerRow> allRows,
			Map<UUID, PlayerSummary> players,
			Map<UUID, List<long[]>> playerPoints // [t, balanceAfter]
	) {
	}

	private Snapshot buildSnapshot(long fromMs, long toMs) {
		Map<UUID, String> names = loadNames();
		Map<String, PurchaseInfo> purchasesByRef = loadPurchases(names);
		Map<String, Deque<SaleInfo>> salesByKey = loadSales(names);

		List<LedgerRow> rows = new ArrayList<>();
		Map<UUID, Long> running = new HashMap<>();
		Map<UUID, PlayerSummary> players = new LinkedHashMap<>();
		Map<UUID, List<long[]>> points = new HashMap<>();

		if (Files.exists(ledgerFile)) {
			try (BufferedReader br = Files.newBufferedReader(ledgerFile, StandardCharsets.UTF_8)) {
				String line;
				while ((line = br.readLine()) != null) {
					if (line.isBlank()) continue;
					JsonObject o;
					try {
						o = JsonParser.parseString(line).getAsJsonObject();
					} catch (RuntimeException ignored) {
						continue;
					}
					if (!o.has("from") || !o.has("to") || !o.has("amount")) continue;
					long seq = o.has("seq") ? o.get("seq").getAsLong() : 0L;
					long t = o.has("t") ? o.get("t").getAsLong() : 0L;
					Acct from = Acct.parse(o.get("from").getAsString());
					Acct to = Acct.parse(o.get("to").getAsString());
					if (from == null || to == null) continue;
					long rowScale = o.has("scale") ? o.get("scale").getAsLong() : 1L;
					long amount = rescale(o.get("amount").getAsLong(), rowScale);
					if (amount <= 0) continue;
					String reason = o.has("reason") ? o.get("reason").getAsString() : "";
					String ref = o.has("ref") ? o.get("ref").getAsString() : "";
					PurchaseInfo pInfo = ref.isEmpty() ? null : purchasesByRef.get(ref);

					if (from.isPlayer()) {
						UUID u = from.uuid();
						String pName = resolveName(u, names);
						long before = running.getOrDefault(u, 0L);
						long after = before - amount;
						running.put(u, after);
						Desc desc = describe(reason, ref, false, to, pInfo, null, names);
						LedgerRow row = new LedgerRow(seq, t, u, pName, false,
								desc.category, desc.detail, desc.counterparty,
								-amount, before, after, reason, ref);
						rows.add(row);
						recordPlayer(players, points, u, pName, t, -amount, after, fromMs, toMs);
					}
					if (to.isPlayer()) {
						UUID u = to.uuid();
						String pName = resolveName(u, names);
						long before = running.getOrDefault(u, 0L);
						long after = before + amount;
						running.put(u, after);
						SaleInfo sInfo = matchSale(u, reason, t, amount, salesByKey);
						Desc desc = describe(reason, ref, true, from, pInfo, sInfo, names);
						LedgerRow row = new LedgerRow(seq, t, u, pName, true,
								desc.category, desc.detail, desc.counterparty,
								amount, before, after, reason, ref);
						rows.add(row);
						recordPlayer(players, points, u, pName, t, amount, after, fromMs, toMs);
					}
				}
			} catch (IOException ignored) {
			}
		}
		return new Snapshot(rows, players, points);
	}

	private static void recordPlayer(Map<UUID, PlayerSummary> players, Map<UUID, List<long[]>> points,
	                                 UUID u, String name, long t, long delta, long after,
	                                 long fromMs, long toMs) {
		PlayerSummary ps = players.computeIfAbsent(u, k -> new PlayerSummary(k, name));
		ps.currentBalance = after;
		ps.totalTx++;
		if (t >= fromMs && t <= toMs) {
			if (delta >= 0) ps.periodInflow += delta;
			else ps.periodOutflow += -delta;
			ps.periodTx++;
		}
		points.computeIfAbsent(u, k -> new ArrayList<>()).add(new long[]{t, after});
	}

	private JsonObject buildChart(Snapshot snap, List<PlayerSummary> sortedPlayers,
	                              UUID selectedUuid, String range, long fromMs, long toMs) {
		JsonObject chart = new JsonObject();
		List<UUID> targets = new ArrayList<>();
		if (selectedUuid != null) {
			targets.add(selectedUuid);
		} else {
			for (int i = 0; i < Math.min(MAX_COMPARE_PLAYERS, sortedPlayers.size()); i++) {
				targets.add(sortedPlayers.get(i).uuid);
			}
		}

		if (targets.isEmpty()) {
			chart.add("t", new JsonArray());
			chart.add("series", new JsonArray());
			return chart;
		}

		long effectiveFrom = fromMs;
		if ("all".equals(range) || effectiveFrom <= 0) {
			long minT = Long.MAX_VALUE;
			for (UUID u : targets) {
				List<long[]> pts = snap.playerPoints.get(u);
				if (pts != null && !pts.isEmpty() && pts.get(0)[0] < minT) {
					minT = pts.get(0)[0];
				}
			}
			effectiveFrom = minT == Long.MAX_VALUE ? toMs - 86_400_000L : minT;
		}

		// Collect candidate timestamps in [effectiveFrom, toMs]
		TreeSet<Long> rawTs = new TreeSet<>();
		rawTs.add(effectiveFrom);
		for (UUID u : targets) {
			List<long[]> pts = snap.playerPoints.get(u);
			if (pts == null) continue;
			for (long[] p : pts) {
				if (p[0] >= effectiveFrom && p[0] <= toMs) {
					rawTs.add(p[0]);
				}
			}
		}
		rawTs.add(toMs);

		List<Long> timeline = downsampleTimeline(new ArrayList<>(rawTs), MAX_CHART_POINTS);

		JsonArray tsArr = new JsonArray();
		for (Long t : timeline) tsArr.add(t);
		chart.add("t", tsArr);

		JsonArray seriesArr = new JsonArray();
		for (UUID u : targets) {
			PlayerSummary ps = snap.players.get(u);
			List<long[]> pts = snap.playerPoints.getOrDefault(u, List.of());
			JsonObject s = new JsonObject();
			s.addProperty("uuid", u.toString());
			s.addProperty("name", ps != null ? ps.name : shortUuid(u));
			JsonArray vals = new JsonArray();
			int idx = 0;
			long bal = 0L;
			for (long t : timeline) {
				while (idx < pts.size() && pts.get(idx)[0] <= t) {
					bal = pts.get(idx)[1];
					idx++;
				}
				vals.add(round2(Money.toEria(bal)));
			}
			s.add("values", vals);
			seriesArr.add(s);
		}
		chart.add("series", seriesArr);
		return chart;
	}

	private static List<Long> downsampleTimeline(List<Long> all, int maxPoints) {
		if (all.size() <= maxPoints) return all;
		List<Long> out = new ArrayList<>(maxPoints);
		double step = (double) (all.size() - 1) / (maxPoints - 1);
		for (int i = 0; i < maxPoints; i++) {
			int idx = (int) Math.round(i * step);
			if (idx >= all.size()) idx = all.size() - 1;
			long v = all.get(idx);
			if (out.isEmpty() || out.get(out.size() - 1) != v) {
				out.add(v);
			}
		}
		long last = all.get(all.size() - 1);
		if (out.get(out.size() - 1) != last) {
			out.set(out.size() - 1, last);
		}
		return out;
	}

	// ---- description enrichment --------------------------------------------

	private record Desc(String category, String detail, String counterparty) {
	}

	private Desc describe(String reason, String ref, boolean inflow, Acct other,
	                      PurchaseInfo pInfo, SaleInfo sInfo, Map<UUID, String> names) {
		String prefix = reason.contains(":") ? reason.substring(0, reason.indexOf(':')) : reason;
		String suffix = reason.contains(":") ? reason.substring(reason.indexOf(':') + 1) : "";
		String otherLabel = acctLabel(other, names);
		String itemFromPurchase = pInfo != null ? formatItem(pInfo.label, pInfo.itemId, pInfo.count) : "";

		return switch (prefix) {
			case "shop.sell" -> {
				String item = sInfo != null
						? formatItem(sInfo.label, sInfo.itemId, sInfo.count)
						: prettifyItemId(suffix);
				yield new Desc("ขายของ (ร้านรับซื้อ)",
						item.isEmpty() ? "ขายของให้ร้านรับซื้อ" : "ขาย " + item,
						"ร้านรับซื้อ");
			}
			case "warehouse.buy" -> new Desc("ซื้อของ (ร้านคลัง)",
					itemFromPurchase.isEmpty() ? "ซื้อของจากร้านคลังเซิร์ฟเวอร์" : "ซื้อ " + itemFromPurchase,
					"ร้านคลังเซิร์ฟเวอร์");
			case "market.sale", "market.buy" -> {
				if (inflow) {
					yield new Desc("ขายของ (ตลาดผู้เล่น)",
							itemFromPurchase.isEmpty() ? "ขายของในตลาดผู้เล่น" : "ขาย " + itemFromPurchase,
							pInfo != null && !pInfo.buyer.isEmpty() ? pInfo.buyer : otherLabel);
				} else {
					yield new Desc("ซื้อของ (ตลาดผู้เล่น)",
							itemFromPurchase.isEmpty() ? "ซื้อของในตลาดผู้เล่น" : "ซื้อ " + itemFromPurchase,
							pInfo != null && !pInfo.seller.isEmpty() ? pInfo.seller : otherLabel);
				}
			}
			case "market.fee" -> new Desc("ค่าธรรมเนียมตลาด",
					itemFromPurchase.isEmpty() ? "ค่าธรรมเนียมตลาดผู้เล่น" : "ค่าธรรมเนียม (" + itemFromPurchase + ")",
					"SYSTEM");
			case "auction.bid" -> new Desc("ประมูลสินค้า",
					itemFromPurchase.isEmpty() ? "วางเงินประมูลสินค้า" : "ประมูล " + itemFromPurchase,
					"ประมูล (Escrow)");
			case "auction.refund" -> new Desc("คืนเงินประมูล",
					"คืนเงินประมูล (ถูกประมูลแซง)",
					"ประมูล (Escrow)");
			case "auction.sale" -> new Desc("ขายประมูล",
					itemFromPurchase.isEmpty() ? "ขายสินค้าประมูลสำเร็จ" : "ขายประมูล " + itemFromPurchase,
					pInfo != null && !pInfo.buyer.isEmpty() ? pInfo.buyer : otherLabel);
			case "auction.server_sale" -> new Desc("ประมูลเซิร์ฟเวอร์",
					itemFromPurchase.isEmpty() ? "ชนะประมูลของเซิร์ฟเวอร์" : "ชนะประมูล " + itemFromPurchase,
					"SYSTEM");
			case "auction.fee" -> new Desc("ค่าธรรมเนียมประมูล",
					"ค่าธรรมเนียมประมูล",
					"SYSTEM");
			case "pay" -> inflow
					? new Desc("รับโอนเงิน", "รับโอนเงินจาก " + otherLabel, otherLabel)
					: new Desc("โอนเงินออก", "โอนเงินให้ " + otherLabel, otherLabel);
			case "home.purchase" -> new Desc("ซื้อสล็อต Home", "ซื้อสล็อต /sethome เพิ่ม", "SYSTEM");
			case "admin.give" -> new Desc("แอดมินเพิ่มเงิน", "แอดมินเพิ่มเงินเข้าบัญชี", "SYSTEM");
			case "admin.take" -> new Desc("แอดมินหักเงิน", "แอดมินหักเงินจากบัญชี", "SYSTEM");
			default -> {
				if (prefix.startsWith("land")) {
					yield new Desc("ที่ดิน", inflow ? "คืนเงินเขตที่ดิน" : "ซื้อ/ขยายเขตที่ดิน", otherLabel);
				}
				String detail = reason.isEmpty() ? (inflow ? "รับเงินเข้า" : "จ่ายเงินออก") : reason;
				yield new Desc(inflow ? "รายรับอื่น ๆ" : "รายจ่ายอื่น ๆ", detail, otherLabel);
			}
		};
	}

	private String acctLabel(Acct a, Map<UUID, String> names) {
		if (a == null) return "-";
		if (a.isSystem()) return "SYSTEM";
		if (a.isEscrow()) return "Escrow (" + a.id() + ")";
		if (a.isPlayer()) return resolveName(a.uuid(), names);
		return a.toString();
	}

	private static String formatItem(String label, String itemId, int count) {
		String name = (label != null && !label.isBlank() && !label.startsWith("minecraft:"))
				? label
				: prettifyItemId(itemId != null && !itemId.isBlank() ? itemId : label);
		if (name.isEmpty()) return "";
		return count > 0 ? name + " x" + count : name;
	}

	private static String prettifyItemId(String id) {
		if (id == null || id.isBlank()) return "";
		String s = id.trim();
		int colon = s.indexOf(':');
		if (colon >= 0) s = s.substring(colon + 1);
		String[] parts = s.split("_");
		StringBuilder sb = new StringBuilder();
		for (String p : parts) {
			if (p.isEmpty()) continue;
			if (sb.length() > 0) sb.append(' ');
			sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
		}
		return sb.toString();
	}

	// ---- auxiliary file readers --------------------------------------------

	private Map<UUID, String> loadNames() {
		Map<UUID, String> names = new HashMap<>();
		if (Files.exists(accountsFile)) {
			try {
				String json = Files.readString(accountsFile, StandardCharsets.UTF_8);
				JsonObject root = JsonParser.parseString(json).getAsJsonObject();
				JsonArray arr = root.has("accounts") && root.get("accounts").isJsonArray()
						? root.getAsJsonArray("accounts") : null;
				if (arr != null) {
					for (JsonElement el : arr) {
						if (!el.isJsonObject()) continue;
						JsonObject o = el.getAsJsonObject();
						String uStr = o.has("uuid") && !o.get("uuid").isJsonNull() ? o.get("uuid").getAsString() : "";
						String name = o.has("name") && !o.get("name").isJsonNull() ? o.get("name").getAsString() : "";
						if (!uStr.isEmpty() && !name.isEmpty()) {
							try {
								names.put(UUID.fromString(uStr), name);
							} catch (IllegalArgumentException ignored) {
							}
						}
					}
				}
			} catch (Exception ignored) {
			}
		}
		return names;
	}

	private Map<String, PurchaseInfo> loadPurchases(Map<UUID, String> names) {
		Map<String, PurchaseInfo> out = new HashMap<>();
		if (!Files.exists(purchasesFile)) return out;
		try (BufferedReader br = Files.newBufferedReader(purchasesFile, StandardCharsets.UTF_8)) {
			String line;
			while ((line = br.readLine()) != null) {
				if (line.isBlank()) continue;
				JsonObject o;
				try {
					o = JsonParser.parseString(line).getAsJsonObject();
				} catch (RuntimeException ignored) {
					continue;
				}
				String buyer = str(o, "buyer");
				String uuidStr = str(o, "uuid");
				putUuidName(names, uuidStr, buyer);
				String seller = str(o, "seller");
				String sellerUuid = str(o, "sellerUuid");
				putUuidName(names, sellerUuid, seller);
				String ref = str(o, "ref");
				if (!ref.isEmpty()) {
					long rowScale = o.has("scale") ? o.get("scale").getAsLong() : 1L;
					long spent = o.has("spent") ? rescale(o.get("spent").getAsLong(), rowScale) : 0L;
					out.put(ref, new PurchaseInfo(
							str(o, "itemId"), str(o, "label"),
							o.has("count") ? o.get("count").getAsInt() : 0,
							spent, buyer, seller));
				}
			}
		} catch (IOException ignored) {
		}
		return out;
	}

	private Map<String, Deque<SaleInfo>> loadSales(Map<UUID, String> names) {
		Map<String, Deque<SaleInfo>> out = new HashMap<>();
		if (!Files.exists(salesFile)) return out;
		try (BufferedReader br = Files.newBufferedReader(salesFile, StandardCharsets.UTF_8)) {
			String line;
			while ((line = br.readLine()) != null) {
				if (line.isBlank()) continue;
				JsonObject o;
				try {
					o = JsonParser.parseString(line).getAsJsonObject();
				} catch (RuntimeException ignored) {
					continue;
				}
				String player = str(o, "player");
				String uuidStr = str(o, "uuid");
				putUuidName(names, uuidStr, player);
				String itemId = str(o, "itemId");
				if (!uuidStr.isEmpty() && !itemId.isEmpty()) {
					long t = o.has("t") ? o.get("t").getAsLong() : 0L;
					long rowScale = o.has("scale") ? o.get("scale").getAsLong() : 1L;
					long earned = o.has("earned") ? rescale(o.get("earned").getAsLong(), rowScale) : 0L;
					int count = o.has("count") ? o.get("count").getAsInt() : 0;
					out.computeIfAbsent(uuidStr + "|" + itemId, k -> new ArrayDeque<>())
							.addLast(new SaleInfo(t, itemId, str(o, "label"), count, earned));
				}
			}
		} catch (IOException ignored) {
		}
		return out;
	}

	private static SaleInfo matchSale(UUID u, String reason, long t, long amount,
	                                  Map<String, Deque<SaleInfo>> salesByKey) {
		if (!reason.startsWith("shop.sell:")) return null;
		String itemId = reason.substring("shop.sell:".length());
		Deque<SaleInfo> q = salesByKey.get(u.toString() + "|" + itemId);
		if (q == null || q.isEmpty()) return null;
		// Peek/consume matching sale within 5 seconds & same earned amount
		for (SaleInfo s : q) {
			if (Math.abs(s.t - t) <= 5_000L && s.earned == amount) {
				q.remove(s);
				return s;
			}
		}
		return null;
	}

	private String resolveName(UUID uuid, Map<UUID, String> names) {
		if (nameLookup != null) {
			String live = nameLookup.apply(uuid);
			if (live != null && !live.isBlank()) {
				names.putIfAbsent(uuid, live);
				return live;
			}
		}
		String cached = names.get(uuid);
		return (cached != null && !cached.isBlank()) ? cached : shortUuid(uuid);
	}

	private static UUID resolveSelectedPlayer(String filter, Map<UUID, PlayerSummary> players) {
		if (filter == null || filter.isBlank() || "all".equalsIgnoreCase(filter)) return null;
		try {
			UUID u = UUID.fromString(filter);
			if (players.containsKey(u)) return u;
		} catch (IllegalArgumentException ignored) {
		}
		String lower = filter.toLowerCase(Locale.ROOT);
		for (PlayerSummary p : players.values()) {
			if (p.name.equalsIgnoreCase(filter)) return p.uuid;
		}
		for (PlayerSummary p : players.values()) {
			if (p.name.toLowerCase(Locale.ROOT).contains(lower)) return p.uuid;
		}
		return null;
	}

	private static void putUuidName(Map<UUID, String> names, String uuidStr, String name) {
		if (uuidStr == null || uuidStr.isBlank() || name == null || name.isBlank()) return;
		if ("server".equalsIgnoreCase(name)) return;
		try {
			names.putIfAbsent(UUID.fromString(uuidStr), name);
		} catch (IllegalArgumentException ignored) {
		}
	}

	private static String shortUuid(UUID u) {
		return u.toString().substring(0, 8);
	}

	private static String str(JsonObject o, String key) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
	}

	private static long rescale(long value, long fromScale) {
		if (fromScale == Money.SCALE) return value;
		if (fromScale <= 0) return value;
		return (value * Money.SCALE) / fromScale;
	}

	private static String safeRange(String raw) {
		if (raw == null) return "7d";
		return switch (raw.trim().toLowerCase(Locale.ROOT)) {
			case "1h", "24h", "7d", "30d", "all" -> raw.trim().toLowerCase(Locale.ROOT);
			default -> "7d";
		};
	}

	private static long rangeStart(String range, long nowMs) {
		return switch (range) {
			case "1h" -> nowMs - 3_600_000L;
			case "24h" -> nowMs - 86_400_000L;
			case "7d" -> nowMs - 7L * 86_400_000L;
			case "30d" -> nowMs - 30L * 86_400_000L;
			default -> 0L;
		};
	}

	private static int clampInt(String raw, int def, int min, int max) {
		if (raw == null || raw.isBlank()) return def;
		try {
			return Math.max(min, Math.min(max, Integer.parseInt(raw.trim())));
		} catch (NumberFormatException e) {
			return def;
		}
	}

	private static double round2(double v) {
		return Math.round(v * 100.0) / 100.0;
	}

	private static String moneyStr(long minor) {
		return String.format(Locale.ROOT, "%.2f", Money.toEria(minor));
	}

	private static String csvCell(String s) {
		if (s == null) return "";
		if (s.indexOf(',') >= 0 || s.indexOf('"') >= 0 || s.indexOf('\n') >= 0) {
			return "\"" + s.replace("\"", "\"\"") + "\"";
		}
		return s;
	}
}
