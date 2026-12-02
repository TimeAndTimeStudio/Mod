package studio.timeandtime.claimmap.status;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import studio.timeandtime.claimmap.AuctionManager;
import studio.timeandtime.claimmap.ClaimMapConfig;
import studio.timeandtime.claimmap.MarketNoticeStore;
import studio.timeandtime.claimmap.Money;
import studio.timeandtime.claimmap.PriceHistoryStore;
import studio.timeandtime.claimmap.PriceService;
import studio.timeandtime.claimmap.PurchaseTracker;
import studio.timeandtime.claimmap.SalesTracker;
import studio.timeandtime.claimmap.ServerMarket;
import studio.timeandtime.claimmap.ServerWarehouse;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Read-only handlers for the market/sales tabs of the status dashboard.
 *
 * <p>Runs on the HTTP threads and only reads persisted JSONL files; it never
 * touches live Minecraft state. Write endpoints (warehouse listing/auction)
 * will be added behind the admin token in a later phase.
 */
public final class MarketWebApi {
	private static final DateTimeFormatter CSV_TIME =
			DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
	private static final int MAX_LIMIT = 5_000;
	private static final int FULL_SCAN_LIMIT = 1_000_000;

	private final ClaimMapConfig config;
	private final SalesTracker sales;
	private final PriceHistoryStore priceHistory;
	private final ServerWarehouse warehouse;
	private final ServerMarket serverMarket;
	private final AuctionManager auctions;
	private final MarketNoticeStore notices;
	private final PurchaseTracker purchases;

	public MarketWebApi(ClaimMapConfig config, SalesTracker sales, PriceHistoryStore priceHistory,
	                    ServerWarehouse warehouse) {
		this(config, sales, priceHistory, warehouse, null, null, null, null);
	}

	public MarketWebApi(ClaimMapConfig config, SalesTracker sales, PriceHistoryStore priceHistory,
	                    ServerWarehouse warehouse, ServerMarket serverMarket, AuctionManager auctions) {
		this(config, sales, priceHistory, warehouse, serverMarket, auctions, null, null);
	}

	public MarketWebApi(ClaimMapConfig config, SalesTracker sales, PriceHistoryStore priceHistory,
	                    ServerWarehouse warehouse, ServerMarket serverMarket, AuctionManager auctions,
	                    MarketNoticeStore notices) {
		this(config, sales, priceHistory, warehouse, serverMarket, auctions, notices, null);
	}

	public MarketWebApi(ClaimMapConfig config, SalesTracker sales, PriceHistoryStore priceHistory,
	                    ServerWarehouse warehouse, ServerMarket serverMarket, AuctionManager auctions,
	                    MarketNoticeStore notices, PurchaseTracker purchases) {
		this.config = config;
		this.sales = sales;
		this.priceHistory = priceHistory;
		this.warehouse = warehouse;
		this.serverMarket = serverMarket;
		this.auctions = auctions;
		this.notices = notices;
		this.purchases = purchases;
	}

	/** {@code /api/sales}: summary + newest sales for the selected range. */
	public String salesJson(Map<String, String> query) {
		String range = safeRange(query.get("range"));
		long to = System.currentTimeMillis();
		long from = rangeStart(range, to);
		int limit = clampInt(query.get("limit"), 200, 1, MAX_LIMIT);

		List<SalesTracker.SaleRecord> all = readAll(from, to, query);
		List<SalesTracker.SaleRecord> rows = all.size() > limit ? all.subList(0, limit) : all;
		SalesTracker.SalesSummary summary = sales.summary(all);

		JsonObject root = new JsonObject();
		root.addProperty("range", range);
		root.addProperty("from", from);
		root.addProperty("to", to);
		root.addProperty("currency", config.currencyName);
		root.addProperty("matched", all.size());
		root.addProperty("returned", rows.size());

		JsonObject s = new JsonObject();
		s.addProperty("transactions", summary.totalTransactions());
		s.addProperty("items", summary.totalSoldItems());
		s.addProperty("coinsPaid", round2(Money.toEria(summary.totalCoinsPaid())));
		s.addProperty("avgUnitPrice", summary.totalSoldItems() > 0
				? round2(Money.toEria(summary.totalCoinsPaid()) / summary.totalSoldItems())
				: 0.0);
		root.add("summary", s);
		root.add("topItems", maps(summary.topItems()));
		root.add("topSellers", maps(summary.topSellers()));

		JsonArray arr = new JsonArray();
		for (SalesTracker.SaleRecord r : rows) arr.add(saleJson(r));
		root.add("sales", arr);
		return root.toString();
	}

	/** {@code /api/sales/items}: per-item totals (all matching sales, newest file lines first). */
	public String itemsJson(Map<String, String> query) {
		String range = safeRange(query.get("range"));
		long to = System.currentTimeMillis();
		long from = rangeStart(range, to);
		List<SalesTracker.SaleRecord> all = readAll(from, to, query);

		JsonObject root = new JsonObject();
		root.addProperty("range", range);
		root.addProperty("from", from);
		root.addProperty("to", to);
		root.addProperty("currency", config.currencyName);
		JsonArray arr = new JsonArray();
		for (Map<String, Object> row : sales.itemStats(all)) {
			JsonObject o = new JsonObject();
			o.addProperty("itemId", String.valueOf(row.get("itemId")));
			o.addProperty("label", String.valueOf(row.get("label")));
			o.addProperty("count", ((Number) row.get("count")).longValue());
			o.addProperty("transactions", ((Number) row.get("transactions")).longValue());
			o.addProperty("earned", round2((Double) row.get("earned")));
			o.addProperty("avgUnitPrice", round2((Double) row.get("avgUnitPrice")));
			o.addProperty("minUnitPrice", round2((Double) row.get("minUnitPrice")));
			o.addProperty("maxUnitPrice", round2((Double) row.get("maxUnitPrice")));
			arr.add(o);
		}
		root.add("items", arr);
		return root.toString();
	}

	/**
	 * {@code /api/sales/history}: time series for the price/volume/multiplier
	 * charts of one item. Actual units/coins come from {@code sales.jsonl};
	 * the sell price and dynamic multiplier come from the daily price-history
	 * files written by {@link PriceService}.
	 */
	public String salesHistoryJson(Map<String, String> query) {
		String itemId = PriceService.normalize(query.get("item") == null ? "" : query.get("item").trim());
		String range = safeHistoryRange(query.get("range"));
		long to = System.currentTimeMillis();
		long from = rangeStart(range, to);
		int stepSec = historyStep(range, from, to, query.get("step"));
		long bucketMs = stepSec * 1000L;

		Map<Long, Bucket> buckets = new TreeMap<>();
		String label = itemId;
		long soldTotal = 0;
		long coinsTotal = 0;

		if (!itemId.isEmpty()) {
			List<SalesTracker.SaleRecord> rows = sales.readRange(from, to, null, itemId,
					FULL_SCAN_LIMIT, Math.max(1, config.statusSalesMaxScan));
			for (SalesTracker.SaleRecord r : rows) {
				if (!itemId.equals(r.itemId())) continue; // exact item only
				if (r.label() != null && !r.label().isBlank()) label = r.label();
				soldTotal += r.count();
				coinsTotal += r.earned();
				Bucket b = buckets.computeIfAbsent(bucketOf(r.t(), bucketMs), k -> new Bucket());
				b.count += r.count();
				b.earned += r.earned();
			}
			if (priceHistory != null) {
				for (PriceHistoryStore.Point p : priceHistory.read(itemId, from, to)) {
					Bucket b = buckets.computeIfAbsent(bucketOf(p.t(), bucketMs), k -> new Bucket());
					if (p.price() > 0.0) {
						b.priceSum += p.price();
						b.priceN++;
					}
					if (p.multiplier() > 0.0) {
						b.multSum += p.multiplier();
						b.multN++;
					}
				}
			}
		}

		JsonArray ts = new JsonArray();
		JsonArray count = new JsonArray();
		JsonArray unitPrice = new JsonArray();
		JsonArray price = new JsonArray();
		JsonArray multiplier = new JsonArray();
		for (Map.Entry<Long, Bucket> e : buckets.entrySet()) {
			Bucket b = e.getValue();
			ts.add(e.getKey());
			count.add(b.count);
			if (b.count > 0) unitPrice.add(round2(Money.toEria(b.earned) / b.count));
			else unitPrice.add(JsonNull.INSTANCE);
			if (b.priceN > 0) price.add(round2(b.priceSum / b.priceN));
			else price.add(JsonNull.INSTANCE);
			if (b.multN > 0) multiplier.add(round4(b.multSum / b.multN));
			else multiplier.add(JsonNull.INSTANCE);
		}

		JsonObject root = new JsonObject();
		root.addProperty("range", range);
		root.addProperty("from", from);
		root.addProperty("to", to);
		root.addProperty("stepSec", stepSec);
		root.addProperty("currency", config.currencyName);
		root.addProperty("itemId", itemId);
		root.addProperty("label", label == null || label.isBlank() ? itemId : label);
		root.addProperty("soldTotal", soldTotal);
		root.addProperty("coinsTotal", round2(Money.toEria(coinsTotal)));
		root.add("t", ts);
		root.add("count", count);
		root.add("unitPrice", unitPrice);
		root.add("price", price);
		root.add("multiplier", multiplier);
		return root.toString();
	}

	/** {@code /api/sales.csv}: the matching sales as a downloadable CSV. */
	public String salesCsv(Map<String, String> query) {
		String range = safeRange(query.get("range"));
		long to = System.currentTimeMillis();
		long from = rangeStart(range, to);
		List<SalesTracker.SaleRecord> all = readAll(from, to, query);

		StringBuilder out = new StringBuilder(256 + all.size() * 96);
		out.append("time,player,item,count,unit_price,earned,source\n");
		for (SalesTracker.SaleRecord r : all) {
			out.append(csv(CSV_TIME.format(Instant.ofEpochMilli(r.t())))).append(',')
					.append(csv(r.player())).append(',')
					.append(csv(r.label() == null || r.label().isBlank() ? r.itemId() : r.label())).append(',')
					.append(r.count()).append(',')
					.append(money(r.unitPrice())).append(',')
					.append(money(r.earned())).append(',')
					.append(csv(r.source())).append('\n');
		}
		return out.toString();
	}

	/** {@code /api/warehouse}: aggregated current stock (read-only, P3). */
	public String warehouseJson(Map<String, String> query) {
		JsonObject root = new JsonObject();
		root.addProperty("currency", config.currencyName);
		JsonArray arr = new JsonArray();
		if (warehouse == null) {
			root.addProperty("totalItems", 0);
			root.addProperty("distinctItems", 0);
			root.addProperty("shards", 0);
			root.addProperty("rows", 0);
			root.add("items", arr);
			return root.toString();
		}
		String filter = query.get("item") == null ? "" : query.get("item").trim().toLowerCase(Locale.ROOT);
		ServerWarehouse.Summary summary = warehouse.summary();
		int returned = 0;
		for (ServerWarehouse.Row r : warehouse.all()) {
			if (!filter.isEmpty() && !r.itemId().toLowerCase(Locale.ROOT).contains(filter)
					&& !r.label().toLowerCase(Locale.ROOT).contains(filter)) continue;
			JsonObject o = new JsonObject();
			o.addProperty("key", r.key());
			o.addProperty("itemId", r.itemId());
			o.addProperty("label", r.label());
			o.addProperty("count", r.count());
			o.addProperty("lastT", r.lastT());
			o.addProperty("source", r.source());
			o.addProperty("fromName", r.fromName());
			o.addProperty("variant", r.itemJson() != null && !r.itemJson().isBlank());
			arr.add(o);
			returned++;
		}
		root.addProperty("totalItems", summary.totalItems());
		root.addProperty("distinctItems", summary.distinctItems());
		root.addProperty("shards", summary.shards());
		root.addProperty("rows", returned);
		root.add("items", arr);
		return root.toString();
	}

	/** {@code /api/warehouse.csv}: the current stock as a downloadable CSV. */
	public String warehouseCsv(Map<String, String> query) {
		StringBuilder out = new StringBuilder(256);
		out.append("item_id,label,count,variant,last_deposit,source,from_name\n");
		if (warehouse != null) {
			String filter = query.get("item") == null ? "" : query.get("item").trim().toLowerCase(Locale.ROOT);
			for (ServerWarehouse.Row r : warehouse.all()) {
				if (!filter.isEmpty() && !r.itemId().toLowerCase(Locale.ROOT).contains(filter)
						&& !r.label().toLowerCase(Locale.ROOT).contains(filter)) continue;
				out.append(csv(r.itemId())).append(',')
						.append(csv(r.label())).append(',')
						.append(r.count()).append(',')
						.append(r.itemJson() != null && !r.itemJson().isBlank() ? "nbt" : "plain").append(',')
						.append(r.lastT() > 0 ? CSV_TIME.format(Instant.ofEpochMilli(r.lastT())) : "").append(',')
						.append(csv(r.source())).append(',')
						.append(csv(r.fromName())).append('\n');
			}
		}
		return out.toString();
	}

	/** {@code /api/warehouse/listings}: server fixed-price listings + server auctions. */
	public String listingsJson(Map<String, String> query) {
		JsonObject root = new JsonObject();
		root.addProperty("currency", config.currencyName);

		JsonArray listings = new JsonArray();
		if (serverMarket != null) {
			String status = query.get("status") == null ? "" : query.get("status").trim().toUpperCase(Locale.ROOT);
			for (ServerMarket.Listing l : serverMarket.all()) {
				if (!status.isEmpty() && !status.equals(l.status)) continue;
				JsonObject o = new JsonObject();
				o.addProperty("kind", "listing");
				o.addProperty("id", l.id);
				o.addProperty("itemId", l.itemId);
				o.addProperty("label", l.label);
				o.addProperty("count", l.count);
				o.addProperty("price", round2(Money.toEria(l.price)));
				o.addProperty("status", l.status);
				o.addProperty("createdAt", l.createdAt);
				if (l.closedAt != null) o.addProperty("closedAt", l.closedAt);
				if (l.buyerName != null && !l.buyerName.isBlank()) o.addProperty("buyerName", l.buyerName);
				listings.add(o);
			}
		}
		root.add("listings", listings);

		JsonArray arr = new JsonArray();
		if (auctions != null) {
			for (AuctionManager.Auction a : auctions.all()) {
				if (!a.serverOwned || a.isCellAuction()) continue;
				JsonObject o = new JsonObject();
				o.addProperty("kind", "auction");
				o.addProperty("id", a.id);
				o.addProperty("itemId", a.itemId);
				o.addProperty("label", a.label);
				o.addProperty("count", a.count);
				o.addProperty("startPrice", round2(Money.toEria(a.startPrice)));
				if (a.buyout != null) o.addProperty("buyout", round2(Money.toEria(a.buyout)));
				o.addProperty("highBid", round2(Money.toEria(a.highBid)));
				if (a.highBidderName != null && !a.highBidderName.isBlank()) {
					o.addProperty("highBidderName", a.highBidderName);
				}
				o.addProperty("status", a.status);
				o.addProperty("createdAt", a.createdAt);
				o.addProperty("endsAt", a.endsAt);
				if (a.winner != null) o.addProperty("winner", a.winner);
				arr.add(o);
			}
		}
		root.add("auctions", arr);
		return root.toString();
	}

	/** {@code /api/market/activity}: recent server-owned listing/auction activity. */
	public String activityJson(Map<String, String> query) {
		JsonObject root = new JsonObject();
		root.addProperty("currency", config.currencyName);
		String scope = query.get("scope") == null ? "server" : query.get("scope").trim().toLowerCase(Locale.ROOT);
		boolean all = "all".equals(scope);
		int limit = clampInt(query.get("limit"), 50, 1, 500);

		JsonArray arr = new JsonArray();
		if (notices != null) {
			for (MarketNoticeStore.Notice n : notices.recent(500)) {
				if (arr.size() >= limit) break;
				if (!all && !MarketNoticeStore.SERVER.equals(n.to)) continue;
				JsonObject o = new JsonObject();
				o.addProperty("id", n.id);
				o.addProperty("t", n.t);
				o.addProperty("type", n.type == null ? "" : n.type);
				o.addProperty("itemId", n.itemId);
				o.addProperty("label", n.label);
				o.addProperty("count", n.count);
				o.addProperty("amount", round2(Money.toEria(n.amount)));
				o.addProperty("fromName", n.fromName == null ? "" : n.fromName);
				o.addProperty("ref", n.ref);
				arr.add(o);
			}
		}
		root.addProperty("scope", all ? "all" : "server");
		root.add("activity", arr);
		return root.toString();
	}

	/** {@code /api/purchases}: summary + newest purchases for the selected range. */
	public String purchasesJson(Map<String, String> query) {
		String range = safeRange(query.get("range"));
		long to = System.currentTimeMillis();
		long from = rangeStart(range, to);
		int limit = clampInt(query.get("limit"), 200, 1, MAX_LIMIT);

		JsonObject root = new JsonObject();
		root.addProperty("range", range);
		root.addProperty("from", from);
		root.addProperty("to", to);
		root.addProperty("currency", config.currencyName);
		if (purchases == null) {
			root.addProperty("matched", 0);
			root.addProperty("returned", 0);
			root.add("summary", new JsonObject());
			root.add("topItems", new JsonArray());
			root.add("topBuyers", new JsonArray());
			root.add("purchases", new JsonArray());
			return root.toString();
		}
		List<PurchaseTracker.PurchaseRecord> all = readPurchases(from, to, query);
		List<PurchaseTracker.PurchaseRecord> rows = all.size() > limit ? all.subList(0, limit) : all;
		PurchaseTracker.PurchaseSummary summary = purchases.summary(all);

		root.addProperty("matched", all.size());
		root.addProperty("returned", rows.size());
		JsonObject s = new JsonObject();
		s.addProperty("transactions", summary.totalTransactions());
		s.addProperty("items", summary.totalItems());
		s.addProperty("coinsSpent", round2(Money.toEria(summary.totalSpent())));
		s.addProperty("avgUnitPrice", summary.totalItems() > 0
				? round2(Money.toEria(summary.totalSpent()) / summary.totalItems())
				: 0.0);
		root.add("summary", s);
		root.add("topItems", maps(summary.topItems()));
		root.add("topBuyers", maps(summary.topBuyers()));

		JsonArray arr = new JsonArray();
		for (PurchaseTracker.PurchaseRecord r : rows) arr.add(purchaseJson(r));
		root.add("purchases", arr);
		return root.toString();
	}

	/** {@code /api/purchases/items}: per-item totals for the purchases tab. */
	public String purchasesItemsJson(Map<String, String> query) {
		String range = safeRange(query.get("range"));
		long to = System.currentTimeMillis();
		long from = rangeStart(range, to);

		JsonObject root = new JsonObject();
		root.addProperty("range", range);
		root.addProperty("from", from);
		root.addProperty("to", to);
		root.addProperty("currency", config.currencyName);
		JsonArray arr = new JsonArray();
		if (purchases != null) {
			for (Map<String, Object> row : purchases.itemStats(readPurchases(from, to, query))) {
				JsonObject o = new JsonObject();
				o.addProperty("itemId", String.valueOf(row.get("itemId")));
				o.addProperty("label", String.valueOf(row.get("label")));
				o.addProperty("count", ((Number) row.get("count")).longValue());
				o.addProperty("transactions", ((Number) row.get("transactions")).longValue());
				o.addProperty("spent", round2((Double) row.get("spent")));
				o.addProperty("avgUnitPrice", round2((Double) row.get("avgUnitPrice")));
				o.addProperty("minUnitPrice", round2((Double) row.get("minUnitPrice")));
				o.addProperty("maxUnitPrice", round2((Double) row.get("maxUnitPrice")));
				arr.add(o);
			}
		}
		root.add("items", arr);
		return root.toString();
	}

	/** {@code /api/purchases.csv}: the matching purchases as a downloadable CSV. */
	public String purchasesCsv(Map<String, String> query) {
		String range = safeRange(query.get("range"));
		long to = System.currentTimeMillis();
		long from = rangeStart(range, to);
		StringBuilder out = new StringBuilder(256);
		out.append("time,buyer,seller,item,count,unit_price,spent,source\n");
		if (purchases != null) {
			for (PurchaseTracker.PurchaseRecord r : readPurchases(from, to, query)) {
				out.append(csv(CSV_TIME.format(Instant.ofEpochMilli(r.t())))).append(',')
						.append(csv(r.buyer())).append(',')
						.append(csv(r.seller())).append(',')
						.append(csv(r.label() == null || r.label().isBlank() ? r.itemId() : r.label())).append(',')
						.append(r.count()).append(',')
						.append(money(r.unitPrice())).append(',')
						.append(money(r.spent())).append(',')
						.append(csv(r.source())).append('\n');
			}
		}
		return out.toString();
	}

	private List<PurchaseTracker.PurchaseRecord> readPurchases(long from, long to, Map<String, String> query) {
		return purchases.readRange(from, to, query.get("player"), query.get("item"),
				FULL_SCAN_LIMIT, Math.max(1, config.statusPurchasesMaxScan));
	}

	private static JsonObject purchaseJson(PurchaseTracker.PurchaseRecord r) {
		JsonObject o = new JsonObject();
		o.addProperty("id", r.id());
		o.addProperty("t", r.t());
		o.addProperty("buyer", r.buyer());
		o.addProperty("seller", r.seller());
		o.addProperty("itemId", r.itemId());
		o.addProperty("label", r.label());
		o.addProperty("count", r.count());
		o.addProperty("unitPrice", round2(Money.toEria(r.unitPrice())));
		o.addProperty("spent", round2(Money.toEria(r.spent())));
		o.addProperty("source", r.source());
		o.addProperty("ref", r.ref());
		return o;
	}

	private List<SalesTracker.SaleRecord> readAll(long from, long to, Map<String, String> query) {
		return sales.readRange(from, to, query.get("player"), query.get("item"),
				FULL_SCAN_LIMIT, Math.max(1, config.statusSalesMaxScan));
	}

	private static JsonObject saleJson(SalesTracker.SaleRecord r) {
		JsonObject o = new JsonObject();
		o.addProperty("id", r.id());
		o.addProperty("t", r.t());
		o.addProperty("player", r.player());
		o.addProperty("itemId", r.itemId());
		o.addProperty("label", r.label());
		o.addProperty("count", r.count());
		o.addProperty("unitPrice", round2(Money.toEria(r.unitPrice())));
		o.addProperty("earned", round2(Money.toEria(r.earned())));
		o.addProperty("source", r.source());
		return o;
	}

	private static JsonArray maps(List<Map<String, Object>> list) {
		JsonArray arr = new JsonArray();
		if (list == null) return arr;
		for (Map<String, Object> row : list) {
			JsonObject o = new JsonObject();
			boolean money = row.containsKey("earned") || row.containsKey("spent");
			for (Map.Entry<String, Object> e : row.entrySet()) {
				Object v = e.getValue();
				if (v instanceof Number n) {
					if (e.getKey().equals("count") || e.getKey().equals("transactions")) {
						o.addProperty(e.getKey(), n.longValue());
					} else if (money) {
						o.addProperty(e.getKey(), round2(Money.toEria(n.longValue())));
					} else {
						o.addProperty(e.getKey(), n.doubleValue());
					}
				} else {
					o.addProperty(e.getKey(), v == null ? "" : v.toString());
				}
			}
			arr.add(o);
		}
		return arr;
	}

	private static String safeRange(String raw) {
		if (raw == null) return "24h";
		return switch (raw) {
			case "1h", "6h", "24h", "7d", "30d", "all" -> raw;
			default -> "24h";
		};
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

	private static int clampInt(String raw, int fallback, int min, int max) {
		if (raw == null || raw.isBlank()) return fallback;
		try {
			int v = Integer.parseInt(raw.trim());
			return Math.max(min, Math.min(max, v));
		} catch (NumberFormatException e) {
			return fallback;
		}
	}

	private static long bucketOf(long t, long bucketMs) {
		return (t / bucketMs) * bucketMs;
	}

	private static String safeHistoryRange(String raw) {
		if (raw == null) return "24h";
		return switch (raw) {
			case "1h", "6h", "24h", "7d", "30d" -> raw;
			default -> "24h";
		};
	}

	private static int historyStep(String range, long from, long to, String raw) {
		int step;
		if (raw != null && !raw.isBlank()) {
			try {
				step = Integer.parseInt(raw.trim());
			} catch (NumberFormatException e) {
				step = defaultHistoryStep(range);
			}
		} else {
			step = defaultHistoryStep(range);
		}
		step = Math.max(10, Math.min(86_400, step));
		long rangeMs = Math.max(1L, to - from);
		int minStep = (int) Math.ceil(rangeMs / 400_000.0); // keep <= ~400 buckets
		return Math.max(step, Math.max(10, minStep));
	}

	private static int defaultHistoryStep(String range) {
		return switch (range) {
			case "1h" -> 60;
			case "6h" -> 300;
			case "7d" -> 3600;
			case "30d" -> 10000;
			default -> 900; // 24h
		};
	}

	private static double round4(double v) {
		return Math.round(v * 10000.0) / 10000.0;
	}

	private static double round2(double v) {
		return Math.round(v * 100.0) / 100.0;
	}

	private static String money(long minorUnits) {
		return String.format(Locale.ROOT, "%.2f", Money.toEria(minorUnits));
	}

	private static String csv(String value) {
		String v = value == null ? "" : value;
		if (v.indexOf(',') < 0 && v.indexOf('"') < 0 && v.indexOf('\n') < 0 && v.indexOf('\r') < 0) return v;
		return '"' + v.replace("\"", "\"\"") + '"';
	}

	private static final class Bucket {
		long count;
		long earned;
		double priceSum;
		int priceN;
		double multSum;
		int multN;
	}
}