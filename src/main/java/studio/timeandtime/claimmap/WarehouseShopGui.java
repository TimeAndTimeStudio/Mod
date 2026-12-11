package studio.timeandtime.claimmap;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;

/**
 * In-game shop for the {@link ServerWarehouse} stock: page 1 lists the items,
 * page 2 lets the player pick 5 / 10 / 16 / 32 / 64 units. Prices come from
 * {@link WarehouseShop} (5x the buy price plus a demand surge) and items are
 * delivered to the mailbox, like every other system purchase.
 */
public final class WarehouseShopGui {
	private static final int PAGE_SIZE = 45;
	private static final int[] OPTIONS = {1, 5, 10, 16, 32, 64, 100};
	/** Slots used for the quantity buttons, one per entry of {@link #OPTIONS} (centered: 1 empty slot left & right). */
	private static final int[] OPTION_SLOTS = {10, 11, 12, 13, 14, 15, 16};

	private WarehouseShopGui() {
	}

	public static void open(ServerPlayer player, EconomyManager economy, String currency, int page) {
		ClaimMap cm = ClaimMap.instance();
		WarehouseShop shop = cm == null ? null : cm.warehouseShop();
		if (shop == null) {
			player.sendSystemMessage(Component.literal("§cร้านคลังเซิร์ฟเวอร์ยังไม่พร้อมใช้งาน"));
			return;
		}
		List<ServerWarehouse.Row> stock = shop.stock();
		if (stock.isEmpty()) {
			// Nothing to show: the shop only ever lists real warehouse stock, which
			// comes from players selling items to the server.
			player.sendSystemMessage(Component.literal(
					"§eยังไม่มีของในคลังเซิร์ฟเวอร์ — ของจะเข้าคลังเมื่อมีผู้เล่นขายให้เซิร์ฟเวอร์ (/sell)"));
			return;
		}
		int maxPages = Math.max(1, (stock.size() + PAGE_SIZE - 1) / PAGE_SIZE);
		int curPage = Math.max(0, Math.min(page, maxPages - 1));
		int start = curPage * PAGE_SIZE;
		int end = Math.min(start + PAGE_SIZE, stock.size());

		SimpleContainer container = new SimpleContainer(54);
		var access = player.level().registryAccess();
		long balance = economy.balance(player.getUUID());

		for (int i = start; i < end; i++) {
			ServerWarehouse.Row row = stock.get(i);
			int slot = i - start;
			long unit = shop.unitPrice(row, access);

			ItemStack display = ItemCodecs.decode(
							ServerWarehouse.deliveryJson(row.itemId(), row.itemJson()), access)
					.orElseGet(() -> new ItemStack(Items.PAPER));
			display.setCount((int) Math.max(1, Math.min(row.count(), display.getMaxStackSize())));

			List<Component> lore = new ArrayList<>();
			lore.add(Component.literal("§7------------------------"));
			lore.add(Component.literal("§eคงเหลือในคลัง: §f" + row.count()));
			lore.add(Component.literal("§eราคา/ชิ้น: §6" + Money.format(unit) + " " + currency));
			int enchantBonus = shop.enchantBonusPercent(row, access);
			if (enchantBonus > 0) {
				lore.add(Component.literal("§d+เอนชานต์ +" + enchantBonus + "%"));
			}
			var sellers = cm.warehouse() == null ? java.util.Map.<String, Long>of() : cm.warehouse().sellersFor(row.key());
			if (!sellers.isEmpty()) {
				lore.add(Component.literal("§7ผู้ลงขายเข้าคลัง:"));
				int shown = 0;
				for (var se : sellers.entrySet()) {
					if (shown < 8) {
						lore.add(Component.literal("§f- " + se.getKey() + " §7(x" + se.getValue() + ")"));
						shown++;
					} else {
						break;
					}
				}
				if (sellers.size() > shown) {
					lore.add(Component.literal("§7... และอีก " + (sellers.size() - shown) + " คน"));
				}
			} else if (row.fromName() != null && !row.fromName().isBlank()) {
				lore.add(Component.literal("§7ผู้ขายเข้าคลัง: §f" + row.fromName()));
			}
			lore.add(Component.literal("§7(ราคาปรับขึ้นเมื่อมีคนซื้อเยอะ)"));
			lore.add(Component.literal("§7------------------------"));
			if (balance < unit) {
				lore.add(Component.literal("§cเงินของคุณไม่พอ"));
			} else {
				lore.add(Component.literal("§a[คลิก] เลือกจำนวน 5 / 10 / 16 / 32 / 64"));
			}
			display.set(DataComponents.LORE, new ItemLore(lore));
			container.setItem(slot, display);
		}

		if (curPage > 0) {
			container.setItem(45, GuiButtons.button(GuiButtons.BACK,
					Component.literal("§e< หน้าก่อนหน้า (" + curPage + "/" + maxPages + ")"), List.of()));
		}
		container.setItem(49, GuiButtons.button(GuiButtons.COIN,
				Component.literal("§6ยอดเงินของคุณ: " + Money.format(balance) + " " + currency),
				List.of(Component.literal("§7หน้า " + (curPage + 1) + "/" + maxPages
						+ " (ทั้งหมด " + stock.size() + " รายการ)"),
						Component.literal("§eคลิกเพื่อรีเฟรช"))));
		if (curPage < maxPages - 1) {
			container.setItem(51, GuiButtons.button(GuiButtons.NEXT,
					Component.literal("§eหน้าถัดไป > (" + (curPage + 2) + "/" + maxPages + ")"), List.of()));
		}
		container.setItem(53, GuiButtons.button(GuiButtons.TAG,
				Component.literal("§b[กลับไปตลาดผู้เล่น]"),
				List.of(Component.literal("§7คลิกเพื่อกลับหน้า /buy ปกติ"))));

		VirtualChestMenu.open(player,
				Component.literal("§0คลังเซิร์ฟเวอร์ (" + (curPage + 1) + "/" + maxPages + ")"),
				6, true, container,
				(slotIndex, button, input, sp) -> {
					if (slotIndex >= 0 && slotIndex < end - start) {
						openQuantity(sp, shop, economy, currency, stock.get(start + slotIndex).key(), curPage);
					} else if (slotIndex == 45 && curPage > 0) {
						open(sp, economy, currency, curPage - 1);
					} else if (slotIndex == 51 && curPage < maxPages - 1) {
						open(sp, economy, currency, curPage + 1);
					} else if (slotIndex == 49) {
						open(sp, economy, currency, curPage);
					} else if (slotIndex == 53) {
						PlayerMarket pm = ClaimMap.instance() == null ? null : ClaimMap.instance().playerMarket();
						if (pm != null) BuyGui.open(sp, pm, economy, currency, 0, false);
					}
				}, null);
	}

	private static void openQuantity(ServerPlayer player, WarehouseShop shop, EconomyManager economy,
	                                 String currency, String rowKey, int returnPage) {
		ServerWarehouse.Row row = shop.find(rowKey);
		if (row == null || row.count() <= 0) {
			player.sendSystemMessage(Component.literal("§cไอเท็มนี้หมดจากคลังแล้ว"));
			open(player, economy, currency, returnPage);
			return;
		}
		var access = player.level().registryAccess();
		long balance = economy.balance(player.getUUID());
		long unit = shop.unitPrice(row, access);

		SimpleContainer container = new SimpleContainer(27);

		container.setItem(4, GuiButtons.button(GuiButtons.BRAND,
				Component.literal("§6§l" + row.label()),
				List.of(Component.literal("§eคงเหลือในคลัง: §f" + row.count() + " ชิ้น"),
						Component.literal("§eราคา/ชิ้น: §6" + Money.format(unit) + " " + currency),
						Component.literal("§eยอดเงินของคุณ: §a" + Money.format(balance) + " " + currency))));

		ItemStack display = ItemCodecs.decode(
						ServerWarehouse.deliveryJson(row.itemId(), row.itemJson()), access)
				.orElseGet(() -> new ItemStack(Items.PAPER));
		display.setCount((int) Math.max(1, Math.min(row.count(), display.getMaxStackSize())));
		container.setItem(22, display);

		int maxQty = shop.maxBuyQty();
		for (int i = 0; i < OPTIONS.length; i++) {
			int qty = OPTIONS[i];
			container.setItem(OPTION_SLOTS[i], buyButton(qty, unit, row.count(), balance, currency, maxQty));
		}
		if (row.count() < OPTIONS[0]) {
			container.setItem(15, buyButton((int) row.count(), unit, row.count(), balance, currency, maxQty));
		}

		container.setItem(18, GuiButtons.button(GuiButtons.BACK,
				Component.literal("§e< ย้อนกลับ"), List.of(Component.literal("§7กลับไปยังรายการของในคลัง"))));

		VirtualChestMenu.open(player, Component.literal("§0เลือกจำนวนที่ต้องการซื้อ"), 3, true, container,
				(slotIndex, button, input, sp) -> {
					if (slotIndex == 18) {
						open(sp, economy, currency, returnPage);
						return;
					}
					int qty = -1;
					for (int i = 0; i < OPTION_SLOTS.length; i++) {
						if (slotIndex == OPTION_SLOTS[i]) {
							qty = OPTIONS[i];
							break;
						}
					}
					if (slotIndex == 15 && row.count() < OPTIONS[0]) qty = (int) row.count();
					if (qty <= 0) return;
					buy(sp, shop, economy, currency, rowKey, qty, returnPage);
				}, null);
	}

	private static ItemStack buyButton(int qty, long unit, long stock, long balance, String currency,
	                                  int maxQty) {
		int shown = Math.min(qty, 64);
		long total;
		try {
			total = Math.multiplyExact(unit, (long) qty);
		} catch (ArithmeticException e) {
			total = Long.MAX_VALUE;
		}
		boolean enoughStock = stock >= qty;
		boolean enoughMoney = balance >= total && total > 0;
		boolean withinLimit = qty <= maxQty;
		boolean enabled = enoughStock && enoughMoney && withinLimit;
		String title = enabled
				? "§a[ซื้อ " + shown + " ชิ้น]"
				: "§8[ซื้อ " + shown + " ชิ้น]";
		List<Component> lore = new ArrayList<>();
		lore.add(Component.literal("§eราคารวม: §6" + Money.format(total) + " " + currency));
		if (!enoughStock) lore.add(Component.literal("§cของในคลังไม่พอ (มี " + stock + ")"));
		if (!enoughMoney) lore.add(Component.literal("§cเงินของคุณไม่พอ (มี " + Money.format(balance) + ")"));
		if (!withinLimit) lore.add(Component.literal("§cเกินจำนวนสูงสุดต่อครั้ง (" + maxQty + ")"));
		if (enabled) lore.add(Component.literal("§7ไอเท็มจะถูกส่งไปยัง /mail"));
		return GuiButtons.button(GuiButtons.CART, Component.literal(title), lore);
	}

	private static void buy(ServerPlayer player, WarehouseShop shop, EconomyManager economy, String currency,
	                        String rowKey, int qty, int returnPage) {
		ServerWarehouse.Row row = shop.find(rowKey);
		if (row == null) {
			player.sendSystemMessage(Component.literal("§cไอเท็มนี้หมดจากคลังแล้ว"));
			open(player, economy, currency, returnPage);
			return;
		}
		if (row.count() < qty) {
			player.sendSystemMessage(Component.literal("§cของในคลังไม่พอ (เหลือ " + row.count() + ")"));
			openQuantity(player, shop, economy, currency, rowKey, returnPage);
			return;
		}
		long unit = shop.unitPrice(row, player.level().registryAccess());
		long total;
		try {
			total = Math.multiplyExact(unit, (long) qty);
		} catch (ArithmeticException e) {
			total = Long.MAX_VALUE;
		}
		long balance = economy.balance(player.getUUID());
		if (balance < total) {
			player.sendSystemMessage(Component.literal("§cเงินของคุณไม่พอ (ราคา "
					+ Money.format(total) + " " + currency + ", มียอด " + Money.format(balance) + ")"));
			openQuantity(player, shop, economy, currency, rowKey, returnPage);
			return;
		}
		WarehouseShop.BuyOutcome outcome = shop.buy(player.getUUID(), player.getGameProfile().name(),
				rowKey, qty, player.level().registryAccess());
		if (outcome.result() == WarehouseShop.Result.OK) {
			player.sendSystemMessage(Component.literal("§a[คลังเซิร์ฟเวอร์] ซื้อ " + outcome.label()
					+ " x" + outcome.qty() + " สำเร็จ! จ่ายไป " + Money.format(outcome.spent()) + " "
					+ currency + " §7(รับของได้ที่ /mail)"));
		} else {
			player.sendSystemMessage(Component.literal("§c[คลังเซิร์ฟเวอร์] ซื้อไม่สำเร็จ: "
					+ errorText(outcome.result())));
		}
		ServerWarehouse.Row after = shop.find(rowKey);
		if (after != null && after.count() > 0) {
			openQuantity(player, shop, economy, currency, rowKey, returnPage);
		} else {
			open(player, economy, currency, returnPage);
		}
	}

	private static String errorText(WarehouseShop.Result result) {
		return switch (result) {
			case INVALID_QTY -> "จำนวนไม่ถูกต้อง";
			case NO_PRICE -> "ไอเท็มนี้ไม่มีราคารับซื้อ จึงยังขายไม่ได้";
			case NOT_ENOUGH_STOCK -> "ของในคลังไม่พอ (อาจมีคนซื้อไปก่อน)";
			case INSUFFICIENT -> "เงินในบัญชีของคุณไม่เพียงพอ";
			case MAILBOX_FULL -> "กล่องรับของ (/mail) เต็ม";
			case FROZEN -> "บัญชีการเงินของคุณถูกระงับ";
			case DISABLED -> "ร้านค้าถูกปิดชั่วคราว";
			case OVERFLOW -> "ยอดเงินเกินขีดจำกัด";
			case IO_ERROR -> "เกิดข้อผิดพลาดในการส่งไอเท็ม";
			default -> "เกิดข้อผิดพลาด (" + result + ")";
		};
	}
}
