package studio.timeandtime.claimmap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pricing half of {@link WarehouseShop}: 5x the server buy price, a demand
 * surge that grows with purchases and decays over time, plus persistence.
 * Buying itself needs a live registry, so {@code recordPurchase} is used to
 * feed demand directly.
 */
class WarehouseShopPriceTest {
	@TempDir
	Path tmp;

	// Real time, so PriceHistoryStore's retention purge keeps the test files.
	private final long[] clock = {System.currentTimeMillis()};
	private ClaimMapConfig cfg;
	private PriceService prices;
	private ServerWarehouse warehouse;
	private WarehouseShop shop;
	private PriceHistoryStore history;

	@BeforeEach
	void setUp() {
		cfg = new ClaimMapConfig(tmp.resolve("claimmap.properties"));
		prices = new PriceService(tmp, cfg, () -> clock[0]);
		prices.applyFetched(Map.of("minecraft:stone", 100L));
		EconomyManager economy = new EconomyManager(tmp, cfg, () -> clock[0]);
		economy.load();
		MailboxManager mailbox = new MailboxManager(tmp.resolve("mailbox.json"), () -> clock[0],
				cfg.mailboxMaxEntries);
		mailbox.load();
		warehouse = new ServerWarehouse(tmp.resolve("market"), cfg, () -> clock[0]);
		shop = new WarehouseShop(warehouse, prices, economy, mailbox, cfg, tmp.resolve("market"),
				() -> clock[0]);
		history = new PriceHistoryStore(tmp.resolve("market"), 30);
		shop.attachHistoryStore(history);
	}

	@Test
	void basePriceIsFiveTimesTheServerBuyPrice() {
		long sell = prices.sellPrice("minecraft:stone").getAsLong();
		assertEquals(7_000L, sell, "100 base * 70% = 70.00 eria");
		assertEquals(35_000L, shop.unitPrice("minecraft:stone"));
		assertEquals(175_000L, shop.totalPrice("minecraft:stone", 5));
	}

	@Test
	void buyingMoreRaisesThePriceAndTimeLowersItAgain() {
		assertEquals(35_000L, shop.unitPrice("minecraft:stone"));
		shop.recordPurchase("minecraft:stone", 64);
		assertEquals(64, shop.pressure("minecraft:stone"));
		assertEquals(128, shop.surgePercent("minecraft:stone"));
		long surged = shop.unitPrice("minecraft:stone");
		assertEquals(79_800L, surged, "35000 * 228%");

		clock[0] += 10 * 60_000L;
		assertEquals(surged, shop.unitPrice("minecraft:stone"),
				"surge must only adjust every 2 hours");

		// 2h tick: 64 units of pressure lose 5% (64 -> 61), so the price drops.
		clock[0] += 110 * 60_000L;
		assertEquals(61, shop.pressure("minecraft:stone"));
		assertEquals(77_700L, shop.unitPrice("minecraft:stone"), "35000 * 222%");

		clock[0] += 400 * 60 * 60_000L;
		assertEquals(0, shop.pressure("minecraft:stone"));
		assertEquals(35_000L, shop.unitPrice("minecraft:stone"));
	}

	@Test
	void surgeIsCappedByTheConfig() {
		shop.recordPurchase("minecraft:stone", 1_000);
		assertEquals(cfg.warehouseShopSurgeMaxPercent, shop.surgePercent("minecraft:stone"));
		assertEquals(140_000L, shop.unitPrice("minecraft:stone"), "35000 * 400%");
	}

	@Test
	void pressureSurvivesARestart() {
		shop.recordPurchase("minecraft:stone", 32);
		int before = shop.pressure("minecraft:stone");

		WarehouseShop reloaded = new WarehouseShop(warehouse, prices,
				new EconomyManager(tmp, cfg, () -> clock[0]),
				new MailboxManager(tmp.resolve("mailbox.json"), () -> clock[0], cfg.mailboxMaxEntries),
				cfg, tmp.resolve("market"), () -> clock[0]);
		assertEquals(before, reloaded.pressure("minecraft:stone"));
		assertEquals(shop.unitPrice("minecraft:stone"), reloaded.unitPrice("minecraft:stone"));
	}

	@Test
	void purchasesAndDecayWriteWarehousePricePoints() {
		shop.recordPurchase("minecraft:stone", 5);
		List<PriceHistoryStore.Point> points = history.read("minecraft:stone",
				clock[0] - 1_000, clock[0] + 1_000);
		assertEquals(1, points.size());
		assertEquals(385.0, points.get(0).shop(), 0.001, "350.00 * 110%");
		assertEquals(0.0, points.get(0).price(), 0.001, "warehouse points leave the sell price empty");

		clock[0] += 2 * 60 * 60_000L;
		shop.applyAllDecay();
		List<PriceHistoryStore.Point> decayed = history.read("minecraft:stone",
				clock[0] - 1_000, clock[0] + 1_000);
		assertEquals(1, decayed.size());
		assertEquals(378.0, decayed.get(0).shop(), 0.001,
				"after the 2-hour tick the surge drops 5% (5 -> 4 units)");
	}

	@Test
	void unknownAndBlockedItemsHaveNoPrice() {
		assertEquals(0L, shop.unitPrice("minecraft:does_not_exist"));
		assertEquals(0L, shop.unitPrice("minecraft:bedrock"));
		assertTrue(Files.exists(tmp.resolve("market")));
	}
}
