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
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Buying half of {@link WarehouseShop}: stock is reserved and removed, money is
 * charged once, the item lands in the mailbox, and every failure leaves both
 * the stock and the balance untouched.
 */
class WarehouseShopBuyTest {
	private static final String ITEM = "minecraft:stone";

	@TempDir
	Path tmp;

	private static final UUID alice = UUID.fromString("11111111-1111-4111-8111-111111111111");
	private static final UUID bob = UUID.fromString("22222222-2222-4222-8222-222222222222");

	private final long[] clock = {5_000L};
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
		cfg.startingBalance = 1_000;
		cfg.mailboxMaxEntries = 500;
		economy = new EconomyManager(tmp, cfg, () -> clock[0]);
		economy.load();
		economy.ensureAccount(alice);
		cfg.startingBalance = 0;
		economy.ensureAccount(bob);
		mailbox = new MailboxManager(tmp.resolve("mailbox.json"), () -> clock[0], cfg.mailboxMaxEntries);
		mailbox.load();
		prices = new PriceService(tmp, cfg, () -> clock[0]);
		prices.applyFetched(Map.of(ITEM, 1L));
		warehouse = new ServerWarehouse(tmp.resolve("market"), cfg, () -> clock[0]);
		warehouse.depositStack(null, ITEM, 100, "หิน", "inventory", "alice");
		shop = new WarehouseShop(warehouse, prices, economy, mailbox, cfg, tmp.resolve("market"),
				() -> clock[0]);
	}

	@Test
	void buyingTakesStockChargesOnceAndDeliversToMail() {
		long before = economy.balance(alice);
		long unit = shop.unitPrice(ITEM);
		assertEquals(500L, unit, "base 1 sells for 1.00 eria (special case) * 5");

		WarehouseShop.BuyOutcome out = shop.buy(alice, "Alice", ITEM, 5, RegistryAccess.EMPTY);

		assertEquals(WarehouseShop.Result.OK, out.result());
		assertEquals(5, out.qty());
		assertEquals(unit * 5, out.spent());
		assertEquals(before - unit * 5, economy.balance(alice));
		assertEquals(1, mailbox.count(alice), "one 5-unit stack in the mailbox");
		ServerWarehouse.Row row = warehouse.find(ITEM);
		assertNotNull(row);
		assertEquals(95, row.count());
		assertEquals(0, economy.sumPlayerBalances() + economy.sumEscrow() + economy.systemNet());
	}

	@Test
	void theNextPurchaseCostsMoreBecauseOfTheSurge() {
		assertEquals(500L, shop.unitPrice(ITEM));
		assertEquals(WarehouseShop.Result.OK, shop.buy(alice, "Alice", ITEM, 5, RegistryAccess.EMPTY).result());
		assertEquals(5, shop.pressure(ITEM));
		assertEquals(550L, shop.unitPrice(ITEM), "500 * 110%");
	}

	@Test
	void notEnoughStockChangesNothing() {
		long before = economy.balance(alice);
		WarehouseShop.BuyOutcome out = shop.buy(alice, "Alice", ITEM, 64, RegistryAccess.EMPTY);

		// 64 is allowed by the quantity cap but the warehouse only holds 100, so
		// this one succeeds; a second 64 must fail.
		assertEquals(WarehouseShop.Result.OK, out.result());
		WarehouseShop.BuyOutcome again = shop.buy(alice, "Alice", ITEM, 64, RegistryAccess.EMPTY);
		assertEquals(WarehouseShop.Result.NOT_ENOUGH_STOCK, again.result());
		assertEquals(before - 64 * 500, economy.balance(alice));
		assertEquals(1, mailbox.count(alice));
		assertEquals(36, warehouse.find(ITEM).count());
	}

	@Test
	void insufficientFundsChangesNothing() {
		WarehouseShop.BuyOutcome out = shop.buy(bob, "Bob", ITEM, 5, RegistryAccess.EMPTY);
		assertEquals(WarehouseShop.Result.INSUFFICIENT, out.result());
		assertEquals(0, economy.balance(bob));
		assertEquals(0, mailbox.count(bob));
		assertEquals(100, warehouse.find(ITEM).count());
	}

	@Test
	void fullMailboxIsRejectedBeforeCharging() {
		MailboxManager small = new MailboxManager(tmp.resolve("small.json"), () -> clock[0], 1);
		small.load();
		small.add(alice, new MailboxManager.MailEntry("mb_fill", "{\"id\":\"" + ITEM + "\"}",
				ITEM, 1, "หิน", "test", clock[0]));
		WarehouseShop smallShop = new WarehouseShop(warehouse, prices, economy, small, cfg,
				tmp.resolve("market"), () -> clock[0]);

		long before = economy.balance(alice);
		WarehouseShop.BuyOutcome out = smallShop.buy(alice, "Alice", ITEM, 5, RegistryAccess.EMPTY);
		assertEquals(WarehouseShop.Result.MAILBOX_FULL, out.result());
		assertEquals(before, economy.balance(alice));
		assertEquals(100, warehouse.find(ITEM).count());
		assertEquals(1, small.count(alice));
	}

	@Test
	void excessQuantityIsRejected() {
		WarehouseShop.BuyOutcome out = shop.buy(alice, "Alice", ITEM, 101, RegistryAccess.EMPTY);
		assertEquals(WarehouseShop.Result.INVALID_QTY, out.result());
		assertEquals(100, warehouse.find(ITEM).count());
		assertNull(warehouse.find("minecraft:missing"));
	}
}
