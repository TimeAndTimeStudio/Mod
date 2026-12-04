package studio.timeandtime.claimmap;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import studio.timeandtime.claimmap.status.MarketWebApi;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Price history backs the charts. Lines written before the buy/shop fields
 * existed must still parse, and the web API must expose the new series.
 */
class PriceHistoryStoreTest {
	@TempDir
	Path tmp;

	private final long now = System.currentTimeMillis();
	private ClaimMapConfig cfg;
	private PriceHistoryStore store;

	@BeforeEach
	void setUp() {
		cfg = new ClaimMapConfig(tmp.resolve("claimmap.properties"));
		store = new PriceHistoryStore(tmp.resolve("market"), 30);
	}

	@Test
	void oldLinesWithoutBuyAndShopStillParse() {
		store.append(now, "minecraft:stone", 70.0, 10, 0.9);
		List<PriceHistoryStore.Point> points = store.read("stone", now - 1_000, now + 1_000);
		assertEquals(1, points.size());
		assertEquals(70.0, points.get(0).price(), 0.001);
		assertEquals(0.0, points.get(0).buy(), 0.001);
		assertEquals(0.0, points.get(0).shop(), 0.001);
	}

	@Test
	void buyAndShopPricesRoundTrip() {
		store.append(now, "minecraft:stone", 65.0, 5, 0.85, 90.5, 350.25);
		List<PriceHistoryStore.Point> points = store.read("minecraft:stone", now - 1_000, now + 1_000);
		assertEquals(1, points.size());
		assertEquals(90.5, points.get(0).buy(), 0.001);
		assertEquals(350.25, points.get(0).shop(), 0.001);
	}

	@Test
	void priceServiceRecordsTheBuyPrice() {
		PriceService prices = new PriceService(tmp.resolve("prices"), cfg, () -> now);
		prices.attachHistoryStore(store);
		prices.applyFetched(Map.of("minecraft:stone", 100L));
		prices.recordSale("minecraft:stone", 10);

		List<PriceHistoryStore.Point> points = store.read("minecraft:stone", now - 1_000, now + 1_000);
		assertFalse(points.isEmpty());
		PriceHistoryStore.Point last = points.get(points.size() - 1);
		assertTrue(last.price() > 0.0, "sell price recorded");
		assertEquals(prices.buyPriceDouble("minecraft:stone"), last.buy(), 0.05);
		assertTrue(last.buy() > last.price(), "buy price must stay above the sell price");
		assertEquals(0.0, last.shop(), 0.001, "PriceService does not know the warehouse price");
	}

	@Test
	void historyApiExposesBuyAndShopSeries() {
		store.append(now, "minecraft:stone", 65.0, 5, 0.85, 90.5, 350.25);
		store.append(now + 1, "minecraft:stone", 64.0, 1, 0.84, 89.0, 340.0);
		SalesTracker sales = new SalesTracker(tmp.resolve("sales"), () -> now, 10_000);
		MarketWebApi api = new MarketWebApi(cfg, sales, store, null, null, null, null);

		JsonObject root = JsonParser.parseString(api.salesHistoryJson(
				Map.of("item", "minecraft:stone", "range", "24h"))).getAsJsonObject();
		JsonArray buy = root.getAsJsonArray("buy");
		JsonArray shop = root.getAsJsonArray("shop");
		assertTrue(buy.size() > 0 && !buy.get(0).isJsonNull());
		assertTrue(shop.size() > 0 && !shop.get(0).isJsonNull());
		assertTrue(buy.get(0).getAsDouble() > root.getAsJsonArray("price").get(0).getAsDouble());
		assertTrue(shop.get(0).getAsDouble() > buy.get(0).getAsDouble());
	}
}
