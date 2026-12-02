package studio.timeandtime.claimmap;

import net.minecraft.SharedConstants;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * P4: items sold to the server through {@link ShopManager#sell} must end up in
 * the {@link ServerWarehouse}, and a failed sale must not deposit anything.
 * Boots the real item registry so {@link ItemCodecs} works as in game.
 */
class ShopWarehouseTest {
	@TempDir
	Path tmp;

	private final UUID alice = UUID.fromString("11111111-1111-4111-8111-111111111111");
	private ClaimMapConfig cfg;
	private EconomyManager economy;
	private MailboxManager mailbox;
	private PriceService prices;
	private ShopManager shop;
	private ServerWarehouse warehouse;
	private SimpleContainer inventory;

	@BeforeEach
	void setUp() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
		// Unit tests have no server, so item data components are never bound by
		// the datapack loader. Bind defaults (with a normal stack size) so
		// ItemStack can hold more than one unit.
		DataComponentMap defaults = DataComponentMap.builder()
				.set(DataComponents.MAX_STACK_SIZE, 64)
				.build();
		BuiltInRegistries.ITEM.listElements().forEach(holder -> {
			if (!holder.areComponentsBound()) holder.bindComponents(defaults);
		});
		ItemRegistryAdapter.init(null);

		cfg = new ClaimMapConfig(tmp.resolve("claimmap.properties"));
		cfg.startingBalance = 1_000;
		cfg.shopMaxQtyPerTx = 2_304;
		economy = new EconomyManager(tmp, cfg, () -> 5_000L);
		economy.load();
		economy.ensureAccount(alice);
		mailbox = new MailboxManager(tmp.resolve("mailbox.json"), () -> 5_000L, cfg.mailboxMaxEntries);
		mailbox.load();
		prices = new PriceService(tmp, cfg, () -> 5_000L);
		prices.applyFetched(Map.of("minecraft:stone", 100L));
		shop = new ShopManager(cfg, economy, mailbox, prices, () -> 5_000L);
		warehouse = new ServerWarehouse(tmp.resolve("market"), cfg, () -> 5_000L);
		shop.attachWarehouse(warehouse);
		inventory = new SimpleContainer(36);
	}

	private int countStone(SimpleContainer c) {
		int n = 0;
		for (int i = 0; i < c.getContainerSize(); i++) {
			ItemStack s = c.getItem(i);
			if (s != null && !s.isEmpty() && s.is(Items.STONE)) n += s.getCount();
		}
		return n;
	}

	@Test
	void sellingMovesItemsFromInventoryToWarehouse() {
		inventory.setItem(0, new ItemStack(Items.STONE, 10));

		ShopManager.SellOutcome o = shop.sell(inventory, alice, "minecraft:stone", 4, "cmd_hand");

		assertEquals(ShopManager.Result.OK, o.result());
		assertEquals(4, o.sold());
		assertEquals(6, countStone(inventory), "only the sold units leave the player");
		assertEquals(4, warehouse.totalItems(), "sold units are kept, not destroyed");
		assertEquals(4L, warehouse.totalsByItem().get("minecraft:stone"));
	}

	@Test
	void repeatedSellsAggregateIntoOneRow() {
		inventory.setItem(0, new ItemStack(Items.STONE, 64));
		assertEquals(ShopManager.Result.OK, shop.sell(inventory, alice, "minecraft:stone", 10, "cmd_all").result());
		inventory.setItem(1, new ItemStack(Items.STONE, 64));
		assertEquals(ShopManager.Result.OK, shop.sell(inventory, alice, "minecraft:stone", 7, "cmd_all").result());

		assertEquals(17, warehouse.totalItems());
		assertEquals(1, warehouse.all().size(), "plain stone is aggregated per itemId");
	}

	@Test
	void failedSellDepositsNothing() {
		inventory.setItem(0, new ItemStack(Items.STONE, 2));

		ShopManager.SellOutcome o = shop.sell(inventory, alice, "minecraft:stone", 5, "cmd_hand");

		assertEquals(ShopManager.Result.NOT_ENOUGH_ITEMS, o.result());
		assertEquals(0, warehouse.totalItems(), "a refused sale must leave the warehouse untouched");
		assertEquals(2, countStone(inventory));
	}

	@Test
	void noWarehouseAttachedIsHarmless() {
		ShopManager bare = new ShopManager(cfg, economy, mailbox, prices, () -> 5_000L);
		inventory.setItem(0, new ItemStack(Items.STONE, 3));

		ShopManager.SellOutcome o = bare.sell(inventory, alice, "minecraft:stone", 3, "cmd_hand");

		assertEquals(ShopManager.Result.OK, o.result(), "selling still works with no warehouse");
		assertNull(warehouse.find("minecraft:stone"));
		assertNotEquals(0L, o.earned());
	}
}
