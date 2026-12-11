package studio.timeandtime.claimmap;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import studio.timeandtime.claimmap.status.IncomeReport;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IncomeReportTest {

	private static final long NOW = 1_796_000_000_000L;

	private static ClaimMapConfig config() {
		return new ClaimMapConfig(Path.of("unused.properties"));
	}

	private static void line(Path file, long t, String from, String to, long amount, String reason) throws Exception {
		JsonObject o = new JsonObject();
		o.addProperty("t", t);
		o.addProperty("from", from);
		o.addProperty("to", to);
		o.addProperty("amount", amount);
		o.addProperty("reason", reason);
		int sep = reason == null ? -1 : reason.indexOf(':');
		if (sep >= 0) o.addProperty("ref", reason.substring(sep + 1));
		Files.writeString(file, o + "\n", StandardCharsets.UTF_8,
				java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
	}

	private static void purchase(Path file, long t, String ref, String itemId, String label, int count,
			long spent) throws Exception {
		JsonObject o = new JsonObject();
		o.addProperty("t", t);
		o.addProperty("ref", ref);
		o.addProperty("itemId", itemId);
		o.addProperty("label", label);
		o.addProperty("count", count);
		o.addProperty("spent", spent);
		o.addProperty("scale", Money.SCALE);
		Files.writeString(file, o + "\n", StandardCharsets.UTF_8,
				java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
	}

	@Test
	void groupsSystemMovementsAndIgnoresPlayerToPlayer(@TempDir Path tmp) throws Exception {
		Path ledger = tmp.resolve("ledger.jsonl");
		line(ledger, NOW - 1000, "P:a", "SYSTEM", 500, "shop.buy:minecraft:dirt");      // inflow shop
		line(ledger, NOW - 900, "SYSTEM", "P:a", 200, "shop.sell:minecraft:dirt");       // outflow expense
		line(ledger, NOW - 800, "P:a", "SYSTEM", 100, "auction.fee:au_1");               // inflow fee
		line(ledger, NOW - 700, "P:a", "SYSTEM", 300, "market.server_sale:sm_1");        // inflow other (no server group)
		line(ledger, NOW - 600, "P:a", "P:b", 999, "market.buy:mk_1");                    // ignored
		line(ledger, NOW - 500, "E:au_1", "P:a", 50, "auction.refund:au_1");             // ignored (escrow)

		IncomeReport report = new IncomeReport(tmp, config(), () -> NOW, () -> 700L);
		JsonObject root = JsonParser.parseString(report.json("24h")).getAsJsonObject();

		assertEquals("24h", root.get("range").getAsString());
		assertEquals(7.0, root.get("systemNet").getAsDouble(), 1e-9);
		JsonObject summary = root.getAsJsonObject("summary");
		assertEquals(9.0, summary.get("inflow").getAsDouble(), 1e-9);
		assertEquals(2.0, summary.get("outflow").getAsDouble(), 1e-9);
		assertEquals(7.0, summary.get("net").getAsDouble(), 1e-9);
		assertEquals(4L, summary.get("transactions").getAsLong());

		JsonObject groups = new JsonObject();
		root.getAsJsonArray("groups").forEach(e -> {
			JsonObject g = e.getAsJsonObject();
			groups.add(g.get("key").getAsString(), g);
		});
		assertEquals(5.0, groups.getAsJsonObject("shop").get("inflow").getAsDouble(), 1e-9);
		assertEquals(2.0, groups.getAsJsonObject("expense").get("outflow").getAsDouble(), 1e-9);
		assertEquals(1.0, groups.getAsJsonObject("fee").get("inflow").getAsDouble(), 1e-9);
		assertEquals(3.0, groups.getAsJsonObject("other").get("net").getAsDouble(), 1e-9);
		// "ยอดขายของเซิร์ฟเวอร์" no longer exists; server-owned sales fall into "other".
		assertFalse(groups.has("server"));

		// time series is aligned to the union of all buckets
		assertEquals(root.getAsJsonArray("t").size(), root.getAsJsonArray("inflow").size());
		assertTrue(root.getAsJsonArray("t").size() >= 1);
		assertTrue(root.has("series"));
		assertEquals(root.getAsJsonArray("t").size(), root.getAsJsonObject("series").getAsJsonArray("fee").size());
	}

	@Test
	void rangeFilterExcludesOlderRows(@TempDir Path tmp) throws Exception {
		Path ledger = tmp.resolve("ledger.jsonl");
		line(ledger, NOW - 2L * 3_600_000L, "P:a", "SYSTEM", 111, "shop.buy:minecraft:dirt"); // 2h ago
		line(ledger, NOW - 60_000L, "P:a", "SYSTEM", 222, "shop.buy:minecraft:dirt");          // 1m ago

		IncomeReport report = new IncomeReport(tmp, config(), () -> NOW, () -> 0L);
		JsonObject oneHour = JsonParser.parseString(report.json("1h")).getAsJsonObject();
		assertEquals(2.22, oneHour.getAsJsonObject("summary").get("inflow").getAsDouble(), 1e-9);

		JsonObject day = JsonParser.parseString(report.json("24h")).getAsJsonObject();
		assertEquals(3.33, day.getAsJsonObject("summary").get("inflow").getAsDouble(), 1e-9);
	}

	@Test
	void warehousePurchasesCountAsShopSales(@TempDir Path tmp) throws Exception {
		Path ledger = tmp.resolve("ledger.jsonl");
		// The in-game server shop / warehouse records purchases as "warehouse.buy",
		// which must land in the "ยอดขายร้านเซิร์ฟเวอร์" (shop) category. A failed
		// purchase refunds the same way and nets against it.
		line(ledger, NOW - 60_000L, "P:a", "SYSTEM", 400, "warehouse.buy:minecraft:dirt");
		line(ledger, NOW - 50_000L, "SYSTEM", "P:a", 100, "warehouse.buy.refund:minecraft:dirt");

		IncomeReport report = new IncomeReport(tmp, config(), () -> NOW, () -> 0L);
		JsonObject root = JsonParser.parseString(report.json("24h")).getAsJsonObject();

		JsonObject groups = new JsonObject();
		root.getAsJsonArray("groups").forEach(e -> {
			JsonObject g = e.getAsJsonObject();
			groups.add(g.get("key").getAsString(), g);
		});
		JsonObject shop = groups.getAsJsonObject("shop");
		assertEquals(4.0, shop.get("inflow").getAsDouble(), 1e-9);
		assertEquals(1.0, shop.get("outflow").getAsDouble(), 1e-9);
		assertEquals(3.0, shop.get("net").getAsDouble(), 1e-9);
	}

	@Test
	void csvContainsLabeledBuckets(@TempDir Path tmp) throws Exception {
		Path ledger = tmp.resolve("ledger.jsonl");
		line(ledger, NOW - 60_000L, "P:a", "SYSTEM", 500, "auction.fee:au_1");

		IncomeReport report = new IncomeReport(tmp, config(), () -> NOW, () -> 0L);
		String csv = report.csv("24h");
		assertTrue(csv.startsWith("time,group,label,inflow,outflow,net,transactions\n"), csv);
		assertTrue(csv.contains(",fee,ค่าธรรมเนียม (ทุกประเภท),5.00,0.00,5.00,1"), csv);
	}

	@Test
	void feesJsonBreaksDownBySource(@TempDir Path tmp) throws Exception {
		Path ledger = tmp.resolve("ledger.jsonl");
		line(ledger, NOW - 60_000L, "P:a", "SYSTEM", 500, "auction.fee:au_1");
		line(ledger, NOW - 50_000L, "P:b", "SYSTEM", 250, "market.fee:pm_1");
		line(ledger, NOW - 40_000L, "P:a", "SYSTEM", 100, "shop.buy:minecraft:dirt"); // not a fee
		purchase(tmp.resolve("purchases.jsonl"), NOW - 50_000L, "pm_1", "minecraft:bread", "Bread", 10, 5000);

		IncomeReport report = new IncomeReport(tmp, config(), () -> NOW, () -> 0L);
		JsonObject root = JsonParser.parseString(report.feesJson("24h")).getAsJsonObject();
		assertEquals(7.5, root.get("total").getAsDouble(), 1e-9);
		assertEquals(2L, root.get("transactions").getAsLong());

		JsonObject byKey = new JsonObject();
		root.getAsJsonArray("sources").forEach(e -> {
			JsonObject g = e.getAsJsonObject();
			byKey.add(g.get("key").getAsString(), g);
		});
		assertEquals(5.0, byKey.getAsJsonObject("auction.fee").get("amount").getAsDouble(), 1e-9);
		assertEquals(1L, byKey.getAsJsonObject("auction.fee").get("count").getAsLong());
		assertEquals(2.5, byKey.getAsJsonObject("market.fee").get("amount").getAsDouble(), 1e-9);

		// the recent market row names the item sold and its gross price
		JsonObject recent = null;
		for (var el : root.getAsJsonArray("recent")) {
			JsonObject o = el.getAsJsonObject();
			if ("market.fee".equals(o.get("source").getAsString())) recent = o;
		}
		assertNotNull(recent);
		assertEquals("Bread", recent.get("item").getAsString());
		assertEquals(10, recent.get("count").getAsInt());
		assertEquals(50.0, recent.get("saleAmount").getAsDouble(), 1e-9);

		// the per-item breakdown groups the market fee by item
		JsonObject marketItem = null;
		for (var el : root.getAsJsonArray("breakdown")) {
			JsonObject o = el.getAsJsonObject();
			if ("market.fee".equals(o.get("source").getAsString())) marketItem = o;
		}
		assertNotNull(marketItem);
		assertEquals("Bread", marketItem.get("item").getAsString());
		assertEquals(2.5, marketItem.get("fee").getAsDouble(), 1e-9);
		assertEquals(50.0, marketItem.get("saleAmount").getAsDouble(), 1e-9);
		assertEquals(10L, marketItem.get("items").getAsLong());

		String csv = report.feesCsv("24h");
		assertTrue(csv.startsWith("source,label,percent,amount,count,share\n"), csv);
		assertTrue(csv.contains("auction.fee,"), csv);
		assertTrue(csv.contains("market.fee,"), csv);
	}

	@Test
	void missingLedgerYieldsEmptyReport(@TempDir Path tmp) {
		IncomeReport report = new IncomeReport(tmp, config(), () -> NOW, () -> 0L);
		JsonObject root = JsonParser.parseString(report.json("24h")).getAsJsonObject();
		assertEquals(0.0, root.getAsJsonObject("summary").get("inflow").getAsDouble(), 1e-9);
		assertEquals(0, root.getAsJsonArray("t").size());
	}
}
