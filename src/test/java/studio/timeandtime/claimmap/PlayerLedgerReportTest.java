package studio.timeandtime.claimmap;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import studio.timeandtime.claimmap.status.PlayerLedgerReport;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PlayerLedgerReportTest {
	@Test
	void tracksRunningBalanceAndItemDetails(@TempDir Path dir) throws Exception {
		UUID alice = UUID.fromString("11111111-1111-1111-1111-111111111111");
		UUID bob = UUID.fromString("22222222-2222-2222-2222-222222222222");
		long baseT = 1_700_000_000_000L;

		String ledger = String.join("\n",
				"{\"seq\":1,\"t\":" + (baseT + 1000) + ",\"from\":\"SYSTEM\",\"to\":\"P:" + alice + "\",\"amount\":10000,\"scale\":100,\"reason\":\"shop.sell:minecraft:diamond\",\"ref\":\"sell:chest_gui\"}",
				"{\"seq\":2,\"t\":" + (baseT + 2000) + ",\"from\":\"P:" + alice + "\",\"to\":\"SYSTEM\",\"amount\":2500,\"scale\":100,\"reason\":\"warehouse.buy\",\"ref\":\"wh_1\"}",
				"{\"seq\":3,\"t\":" + (baseT + 3000) + ",\"from\":\"P:" + alice + "\",\"to\":\"P:" + bob + "\",\"amount\":1500,\"scale\":100,\"reason\":\"pay\",\"ref\":\"\"}"
		) + "\n";
		Files.writeString(dir.resolve("ledger.jsonl"), ledger, StandardCharsets.UTF_8);

		String sales = "{\"t\":" + (baseT + 1005) + ",\"player\":\"Alice\",\"uuid\":\"" + alice + "\",\"itemId\":\"minecraft:diamond\",\"label\":\"Diamond\",\"count\":2,\"earned\":10000,\"scale\":100}\n";
		Files.writeString(dir.resolve("sales.jsonl"), sales, StandardCharsets.UTF_8);

		String purchases = "{\"t\":" + (baseT + 2005) + ",\"buyer\":\"Alice\",\"uuid\":\"" + alice + "\",\"seller\":\"server\",\"sellerUuid\":\"\",\"itemId\":\"minecraft:oak_log\",\"label\":\"Oak Log\",\"count\":16,\"spent\":2500,\"scale\":100,\"ref\":\"wh_1\"}\n";
		Files.writeString(dir.resolve("purchases.jsonl"), purchases, StandardCharsets.UTF_8);

		ClaimMapConfig cfg = new ClaimMapConfig(dir.resolve("claimmap.properties"));
		PlayerLedgerReport report = new PlayerLedgerReport(dir, cfg, () -> baseT + 10_000,
				u -> u.equals(alice) ? "Alice" : (u.equals(bob) ? "Bob" : null));

		JsonObject root = JsonParser.parseString(report.json(Map.of("player", "Alice", "range", "all"))).getAsJsonObject();
		assertEquals("Alice", root.get("selectedName").getAsString());
		JsonObject summary = root.getAsJsonObject("summary");
		assertEquals(60.0, summary.get("currentBalance").getAsDouble(), 0.001);
		assertEquals(100.0, summary.get("inflow").getAsDouble(), 0.001);
		assertEquals(40.0, summary.get("outflow").getAsDouble(), 0.001);
		assertEquals(3, summary.get("transactions").getAsInt());

		JsonArray entries = root.getAsJsonArray("entries");
		assertEquals(3, entries.size());
		// Newest first: seq 3 (pay -15 -> 60), seq 2 (warehouse.buy -25 -> 75), seq 1 (shop.sell +100 -> 100)
		JsonObject e0 = entries.get(0).getAsJsonObject();
		assertEquals(-15.0, e0.get("delta").getAsDouble(), 0.001);
		assertEquals(75.0, e0.get("balanceBefore").getAsDouble(), 0.001);
		assertEquals(60.0, e0.get("balanceAfter").getAsDouble(), 0.001);
		assertEquals("Bob", e0.get("counterparty").getAsString());

		JsonObject e1 = entries.get(1).getAsJsonObject();
		assertEquals(-25.0, e1.get("delta").getAsDouble(), 0.001);
		assertEquals(100.0, e1.get("balanceBefore").getAsDouble(), 0.001);
		assertEquals(75.0, e1.get("balanceAfter").getAsDouble(), 0.001);
		assertTrue(e1.get("detail").getAsString().contains("Oak Log x16"));

		JsonObject e2 = entries.get(2).getAsJsonObject();
		assertEquals(100.0, e2.get("delta").getAsDouble(), 0.001);
		assertEquals(0.0, e2.get("balanceBefore").getAsDouble(), 0.001);
		assertEquals(100.0, e2.get("balanceAfter").getAsDouble(), 0.001);
		assertTrue(e2.get("detail").getAsString().contains("Diamond x2"));

		// Chart has Alice series ending at 60.0
		JsonObject chart = root.getAsJsonObject("chart");
		JsonArray series = chart.getAsJsonArray("series");
		assertEquals(1, series.size());
		JsonArray vals = series.get(0).getAsJsonObject().getAsJsonArray("values");
		assertEquals(60.0, vals.get(vals.size() - 1).getAsDouble(), 0.001);

		// CSV works
		String csv = report.csv(Map.of("player", "Alice", "range", "all"));
		assertTrue(csv.contains("balance_before,balance_after"));
		assertTrue(csv.contains("Oak Log x16"));
	}
}
