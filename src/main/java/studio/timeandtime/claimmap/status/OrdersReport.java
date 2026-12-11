package studio.timeandtime.claimmap.status;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import studio.timeandtime.claimmap.ClaimMapConfig;
import studio.timeandtime.claimmap.Money;
import studio.timeandtime.claimmap.OrderManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Read-only view of the order board for the status dashboard. It never touches
 * live Minecraft state: every field comes from the in-memory {@link OrderManager}
 * which is already synchronized.
 */
public final class OrdersReport {
	private final OrderManager orders;
	private final ClaimMapConfig config;
	private final LongSupplier now;

	public OrdersReport(OrderManager orders, ClaimMapConfig config, LongSupplier now) {
		this.orders = orders;
		this.config = config;
		this.now = now;
	}

	public String json(Map<String, String> query) {
		List<OrderManager.Order> rows = filter(query);
		JsonObject root = new JsonObject();
		root.addProperty("currency", config == null ? "Coin" : config.currencyName);
		root.addProperty("total", rows.size());

		JsonObject counts = new JsonObject();
		for (String status : List.of(OrderManager.OPEN, OrderManager.FILLED, OrderManager.CANCELLED,
				OrderManager.EXPIRED)) {
			counts.addProperty(status, 0);
		}
		JsonArray arr = new JsonArray();
		for (OrderManager.Order o : rows) {
			counts.addProperty(o.status, counts.get(o.status).getAsInt() + 1);
			arr.add(row(o));
		}
		root.add("counts", counts);
		root.add("orders", arr);
		return root.toString();
	}

	public String csv(Map<String, String> query) {
		List<OrderManager.Order> rows = filter(query);
		StringBuilder out = new StringBuilder(256);
		out.append("id,item,itemId,count,unitPrice,total,buyer,status,createdAt,expiresAt,filler\n");
		for (OrderManager.Order o : rows) {
			out.append(csvCell(o.id)).append(',')
					.append(csvCell(o.label)).append(',')
					.append(csvCell(o.itemId)).append(',')
					.append(o.count).append(',')
					.append(money(o.price)).append(',')
					.append(money(o.total())).append(',')
					.append(csvCell(o.buyerName)).append(',')
					.append(csvCell(o.status)).append(',')
					.append(o.createdAt).append(',')
					.append(o.expiresAt).append(',')
					.append(csvCell(o.fillerName)).append('\n');
		}
		return out.toString();
	}

	private JsonObject row(OrderManager.Order o) {
		JsonObject j = new JsonObject();
		j.addProperty("id", o.id);
		j.addProperty("item", o.label);
		j.addProperty("itemId", o.itemId);
		j.addProperty("count", o.count);
		j.addProperty("price", Money.toEria(o.price));
		j.addProperty("total", Money.toEria(o.total()));
		j.addProperty("buyer", o.buyerName);
		j.addProperty("status", o.status);
		j.addProperty("createdAt", o.createdAt);
		j.addProperty("expiresAt", o.expiresAt);
		if (o.fillerName != null) j.addProperty("filler", o.fillerName);
		if (o.filledAt != null) j.addProperty("filledAt", o.filledAt);
		if (o.closedAt != null) j.addProperty("closedAt", o.closedAt);
		return j;
	}

	private List<OrderManager.Order> filter(Map<String, String> query) {
		String status = query == null ? null : query.get("status");
		String player = query == null ? null : query.get("player");
		String range = query == null ? null : query.get("range");
		long from = rangeStart(range, now.getAsLong());
		String needle = player == null ? "" : player.trim().toLowerCase(Locale.ROOT);

		List<OrderManager.Order> out = new ArrayList<>();
		if (orders == null) return out;
		for (OrderManager.Order o : orders.all()) {
			if (status != null && !status.isBlank() && !status.equalsIgnoreCase(o.status)) continue;
			if (from > 0 && o.createdAt < from) continue;
			if (!needle.isEmpty()) {
				String buyer = o.buyerName == null ? "" : o.buyerName.toLowerCase(Locale.ROOT);
				if (!buyer.contains(needle)) continue;
			}
			out.add(o);
		}
		out.sort((a, b) -> Long.compare(b.createdAt, a.createdAt));
		return out;
	}

	private static long rangeStart(String range, long now) {
		if (range == null) return 0L;
		return switch (range) {
			case "24h" -> now - 86_400_000L;
			case "7d" -> now - 7L * 86_400_000L;
			case "30d" -> now - 30L * 86_400_000L;
			default -> 0L;
		};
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
