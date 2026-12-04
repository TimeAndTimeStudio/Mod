package studio.timeandtime.claimmap;

import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The warehouse shop must only ever list and sell units that are really in the
 * warehouse. Stock comes exclusively from player sales, so an empty warehouse
 * means an empty shop and no amount of pricing can conjure items.
 */
class WarehouseShopStockTest {
	private static final String STONE = "minecraft:stone";
	private static final String DIRT = "minecraft:dirt";
	private static final String UNPRICED = "minecraft:command_block";

	@TempDir
	Path tmp;

	private final long[] clock = {System.currentTimeMillis()};
	private static final UUID alice = UUID.fromString("11111111-1111-4111-8111-111111111111");

	private ClaimMapConfig cfg;
	private EconomyManager economy;
	private MailboxManager mailbox;
	private PriceService prices;
	private ServerWarehouse warehouse;
	private WarehouseShop shop;

	@BeforeEach
	void setUp() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
		DataComponentMap defaults = DataComponentMap.builder()
				.set(DataComponents.MAX_STACK_SIZE, 64)
				.build();
		BuiltInRegistries.ITEM.listElements().forEach(holder -> {
			if (!holder.areComponentsBound()) holder.bindComponents(defaults);
		});
		ItemRegistryAdapter.init(null);

		cfg = new ClaimMapConfig(tmp.resolve("claimmap.properties"));
		cfg.startingBalance = 10_000;
		cfg.mailboxMaxEntries = 500;
		economy = new EconomyManager(tmp, cfg, () -> clock[0]);
		economy.load();
		economy.ensureAccount(alice);
		mailbox = new MailboxManager(tmp.resolve("mailbox.json"), () -> clock[0], cfg.mailboxMaxEntries);
		mailbox.load();
		prices = new PriceService(tmp, cfg, () -> clock[0]);
		warehouse = new ServerWarehouse(tmp.resolve("market"), cfg, () -> clock[0]);
		shop = new WarehouseShop(warehouse, prices, economy, mailbox, cfg, tmp.resolve("market"),
				() -> clock[0]);
	}

	@Test
	void emptyWarehouseMeansEmptyShopEvenWhenItemsHavePrices() {
		prices.applyFetched(Map.of(STONE, 1L, DIRT, 2L));
		assertTrue(shop.stock().isEmpty(), "no stock, nothing to show");
		assertTrue(shop.buy(alice, "Alice", STONE, 5, RegistryAccess.EMPTY).result()
				== WarehouseShop.Result.NOT_ENOUGH_STOCK);
	}

	@Test
	void onlySellableStockedRowsAreListed() {
		prices.applyFetched(Map.of(STONE, 1L, DIRT, 2L));
		prices.setBlocked(DIRT, true);
		warehouse.depositStack(null, STONE, 10, "หิน", "inventory", "alice");
		warehouse.depositStack(null, DIRT, 4, "ดิน", "inventory", "bob");
		warehouse.depositStack(null, UNPRICED, 3, "บล็อกคำสั่ง", "inventory", "carol");

		List<ServerWarehouse.Row> rows = shop.stock();
		assertEquals(1, rows.size(), "blocked and unpriced stock never appears in the shop");
		assertEquals(STONE, rows.get(0).itemId());
		assertEquals(10, rows.get(0).count());
		assertTrue(rows.stream().allMatch(r -> r.count() > 0));
	}

	@Test
	void buyingAllUnitsRemovesTheItemFromTheShop() {
		prices.applyFetched(Map.of(STONE, 1L));
		warehouse.depositStack(null, STONE, 5, "หิน", "inventory", "alice");
		assertEquals(1, shop.stock().size());

		WarehouseShop.BuyOutcome out = shop.buy(alice, "Alice", STONE, 5, RegistryAccess.EMPTY);
		assertEquals(WarehouseShop.Result.OK, out.result());
		assertTrue(warehouse.all().isEmpty(), "no phantom stock left behind");
		assertTrue(shop.stock().isEmpty(), "sold out, so the shop shows nothing");
	}
}
