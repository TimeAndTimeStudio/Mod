package studio.timeandtime.claimmap;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Two-screen in-game order board:
 * <ol>
 *   <li>the list of OPEN orders — click one to deliver the wanted items (an
 *       inline confirm bar appears), or your own order to cancel it;</li>
 *   <li>the create screen — pick the item (held item / catalog entry), the
 *       quantity and the unit price, then post the order and hold the money.</li>
 * </ol>
 * Delivered goods are mailed to the poster, so an offline poster is fine.
 */
public final class OrderGui {
	private static final int PAGE_SIZE = 45;
	private static final int[] OPTIONS = {1, 5, 10, 16, 32, 64};
	private static final int[] OPTION_SLOTS = {10, 11, 12, 13, 14, 15};
	private static final long[] PRICE_STEPS = {-1000L, -100L, 100L, 1000L};
	private static final int[] PRICE_SLOTS = {18, 19, 20, 21};

	/** orderId the player has selected to deliver, waiting for the confirm click. */
	private static final Map<UUID, String> pending = new ConcurrentHashMap<>();

	private OrderGui() {
	}

	public static void open(ServerPlayer player, int page) {
		ClaimMap cm = ClaimMap.instance();
		OrderManager orders = cm == null ? null : cm.orders();
		if (orders == null) {
			player.sendSystemMessage(Component.literal("§cระบบออเดอร์ยังไม่พร้อมใช้งาน"));
			return;
		}
		if (orders.isDisabled()) {
			player.sendSystemMessage(Component.literal("§cระบบออเดอร์ถูกปิดชั่วคราว — แจ้งแอดมิน"));
			return;
		}
		List<OrderManager.Order> list = orders.openOrders();
		int maxPages = Math.max(1, (list.size() + PAGE_SIZE - 1) / PAGE_SIZE);
		int curPage = Math.max(0, Math.min(page, maxPages - 1));
		int start = curPage * PAGE_SIZE;
		int end = Math.min(start + PAGE_SIZE, list.size());

		SimpleContainer container = new SimpleContainer(54);
		var access = player.level().registryAccess();
		String currency = cm.config() == null ? "Coin" : cm.config().currencyName;
		long balance = cm.economy() == null ? 0L : cm.economy().balance(player.getUUID());

		for (int i = start; i < end; i++) {
			OrderManager.Order o = list.get(i);
			int slot = i - start;
			boolean own = o.buyer.equals(player.getUUID().toString());
			int have = countInInventory(player, o.itemId);

			ItemStack display = stackFor(o.itemId);
			display.setCount((int) Math.max(1, Math.min(o.count, display.getMaxStackSize())));
			List<Component> lore = new ArrayList<>();
			lore.add(Component.literal("§7------------------------"));
			lore.add(Component.literal("§eผู้ลง: §f" + safe(o.buyerName) + (own ? " §a(ของคุณ)" : "")));
			lore.add(Component.literal("§eต้องการ: §f" + o.count + " §7ชิ้น"));
			lore.add(Component.literal("§eราคา/ชิ้น: §6" + Money.format(o.price) + " " + currency));
			lore.add(Component.literal("§eรวมทั้งสิ้น: §6" + Money.format(o.total()) + " " + currency));
			lore.add(Component.literal("§eเหลือเวลา: §f" + timeLeft(o.expiresAt)));
			lore.add(Component.literal("§7------------------------"));
			if (own) {
				lore.add(Component.literal("§c[คลิก] ยกเลิกออเดอร์นี้ (คืนเงินที่กันไว้)"));
			} else if (have >= o.count) {
				lore.add(Component.literal("§a[คลิกซ้าย] ส่งของให้ออเดอร์นี้"));
			} else {
				lore.add(Component.literal("§cของคุณมี " + have + "/" + o.count + " ชิ้น — ยังส่งไม่ได้"));
			}
			display.set(DataComponents.LORE, new ItemLore(lore));
			container.setItem(slot, display);
		}

		if (list.isEmpty()) {
			container.setItem(22, GuiButtons.button(GuiButtons.TAG,
					Component.literal("§7ยังไม่มีออเดอร์เปิดอยู่"),
					List.of(Component.literal("§eกดปุ่ม §b[+ ลงออเดอร์] §eเพื่อลงออเดอร์ใหม่"),
							Component.literal("§7หรือถือของในมือแล้วพิมพ์ §b/order"))));
		}

		if (curPage > 0) {
			container.setItem(45, GuiButtons.button(GuiButtons.BACK,
					Component.literal("§e< หน้าก่อนหน้า (" + curPage + "/" + maxPages + ")"), List.of()));
		}
		container.setItem(49, GuiButtons.button(GuiButtons.CART,
				Component.literal("§a[+ ลงออเดอร์]"),
				List.of(Component.literal("§7บอกว่าต้องการของชิ้นไหน กี่ชิ้น ราคาเท่าไร"),
						Component.literal("§7ระบบจะ§cกันเงิน§7ไว้ให้ทันที"),
						Component.literal("§8ถือของในมือแล้วกดปุ่มนี้เพื่อตั้งค่าเริ่มต้นอัตโนมัติ"))));
		container.setItem(4, GuiButtons.button(GuiButtons.BRAND,
				Component.literal("§6§lกระดานออเดอร์ §7(" + (curPage + 1) + "/" + maxPages + ")"),
				List.of(Component.literal("§7ออเดอร์เปิดอยู่ทั้งหมด: §f" + list.size() + " ใบ"),
						Component.literal("§6ยอดเงินของคุณ: §f" + Money.format(balance) + " " + currency),
						Component.literal("§7คลิกออเดอร์เพื่อส่งของหรือยกเลิก"))));
		if (curPage < maxPages - 1) {
			container.setItem(51, GuiButtons.button(GuiButtons.NEXT,
					Component.literal("§eหน้าถัดไป > (" + (curPage + 2) + "/" + maxPages + ")"), List.of()));
		}
		container.setItem(53, GuiButtons.button(GuiButtons.BACK,
				Component.literal("§7[ปิด]"), List.of(Component.literal("§7กด Esc ก็ปิดได้"))));

		// Inline confirmation bar for a selected delivery.
		String selectedId = pending.get(player.getUUID());
		OrderManager.Order selected = selectedId == null ? null : orders.find(selectedId);
		if (selected != null && selected.isOpen() && !selected.buyer.equals(player.getUUID().toString())) {
			container.setItem(48, GuiButtons.button(GuiButtons.TAG,
					Component.literal("§a[✔ ยืนยันส่งของ]"),
					List.of(Component.literal("§7ส่ง §f" + selected.label + " §7x" + selected.count),
							Component.literal("§7รับเงิน §6" + Money.format(selected.total()) + " " + currency))));
			container.setItem(50, GuiButtons.button(GuiButtons.ABANDON,
					Component.literal("§c[✘ ยกเลิกการส่ง]"), List.of()));
		} else if (selectedId != null) {
			pending.remove(player.getUUID());
		}

		VirtualChestMenu.open(player,
				Component.literal("§0กระดานออเดอร์ (" + (curPage + 1) + "/" + maxPages + ")"),
				6, true, container,
				(slotIndex, button, clickedStack, sp) -> {
					OrderManager mgr = orders;
					if (slotIndex >= 0 && slotIndex < end - start) {
						clickOrder(sp, mgr, list.get(start + slotIndex), curPage);
					} else if (slotIndex == 45 && curPage > 0) {
						pending.remove(sp.getUUID());
						open(sp, curPage - 1);
					} else if (slotIndex == 51 && curPage < maxPages - 1) {
						pending.remove(sp.getUUID());
						open(sp, curPage + 1);
					} else if (slotIndex == 49) {
						pending.remove(sp.getUUID());
						startCreateFromHeld(sp);
					} else if (slotIndex == 48) {
						confirmDelivery(sp, mgr);
					} else if (slotIndex == 50) {
						pending.remove(sp.getUUID());
						open(sp, curPage);
					} else if (slotIndex == 53) {
						pending.remove(sp.getUUID());
						sp.closeContainer();
					}
				}, null);
	}

	private static void clickOrder(ServerPlayer sp, OrderManager mgr, OrderManager.Order o, int page) {
		if (o.buyer.equals(sp.getUUID().toString())) {
			OrderManager.Result r = mgr.cancel(sp.getUUID(), false, o.id);
			sp.sendSystemMessage(Component.literal(r == OrderManager.Result.OK
					? "§aยกเลิกออเดอร์แล้ว — เงินที่กันไว้คืนเข้ากระเป๋าแล้ว"
					: "§cยกเลิกไม่สำเร็จ: " + errorText(r)));
			pending.remove(sp.getUUID());
			open(sp, page);
			return;
		}
		if (countInInventory(sp, o.itemId) < o.count) {
			sp.sendSystemMessage(Component.literal("§cคุณต้องมี " + o.count + " ชิ้นของ "
					+ ItemRegistryAdapter.label(o.itemId) + " ไว้ในกระเป๋าก่อน"));
			return;
		}
		pending.put(sp.getUUID(), o.id);
		open(sp, page);
	}

	private static void confirmDelivery(ServerPlayer sp, OrderManager mgr) {
		String id = pending.remove(sp.getUUID());
		if (id == null) return;
		OrderManager.Order o = mgr.find(id);
		if (o == null || !o.isOpen()) {
			sp.sendSystemMessage(Component.literal("§cออเดอร์นี้ปิดไปแล้ว"));
			open(sp, 0);
			return;
		}
		List<OrderManager.Delivery> deliveries = takeItems(sp, o.itemId, o.count);
		if (deliveries == null) {
			sp.sendSystemMessage(Component.literal("§cของคุณมีของไม่ครบแล้ว กรุณาลองใหม่"));
			open(sp, 0);
			return;
		}
		OrderManager.Result r = mgr.fill(sp.getUUID(), sp.getGameProfile().name(), o.id, deliveries);
		if (r != OrderManager.Result.OK) {
			giveBack(sp, deliveries);
			sp.sendSystemMessage(Component.literal("§cส่งของไม่สำเร็จ: " + errorText(r)));
		} else {
			sp.sendSystemMessage(Component.literal("§a[ออเดอร์] ส่งของสำเร็จ! ได้รับ "
					+ Money.format(o.total()) + " " + (ClaimMap.instance() == null ? "Coin"
							: ClaimMap.instance().config().currencyName)));
		}
		open(sp, 0);
	}

	// ---- create screen ------------------------------------------------------

	/** Opens the create screen pre-filled from the held item; falls back to a message. */
	public static void startCreateFromHeld(ServerPlayer player) {
		ItemStack held = player.getMainHandItem();
		if (held == null || held.isEmpty()) {
			player.sendSystemMessage(Component.literal("§eถือไอเท็มที่ต้องการไว้ในมือ แล้วกดปุ่มนี้อีกครั้ง"));
			return;
		}
		String itemId = ItemCodecs.idOf(held);
		int count = Math.max(1, Math.min(64, held.getCount()));
		openCreate(player, itemId, count, suggestPrice(itemId));
	}

	public static void openCreate(ServerPlayer player, String itemId, int count, long price) {
		ClaimMap cm = ClaimMap.instance();
		OrderManager orders = cm == null ? null : cm.orders();
		if (orders == null) {
			player.sendSystemMessage(Component.literal("§cระบบออเดอร์ยังไม่พร้อมใช้งาน"));
			return;
		}
		String validId = itemId.contains(":") ? itemId : "minecraft:" + itemId;
		String label = ItemRegistryAdapter.label(validId);
		int qty = Math.max(1, Math.min(2304, count));
		long unit = Math.max(1L, price);
		String currency = cm.config() == null ? "Coin" : cm.config().currencyName;
		long balance = cm.economy() == null ? 0L : cm.economy().balance(player.getUUID());
		long total = safeTotal(unit, qty);

		SimpleContainer container = new SimpleContainer(27);
		container.setItem(0, GuiButtons.button(GuiButtons.BACK,
				Component.literal("§e< กลับไปกระดานออเดอร์"), List.of()));

		ItemStack icon = stackFor(validId);
		icon.set(DataComponents.CUSTOM_NAME, Component.literal("§6" + label));
		icon.set(DataComponents.LORE, new ItemLore(List.of(
				Component.literal("§7รหัสไอเท็ม: §8" + validId),
				Component.literal("§eจำนวน: §f" + qty + " ชิ้น"),
				Component.literal("§eราคา/ชิ้น: §6" + Money.format(unit) + " " + currency),
				Component.literal("§eรวมทั้งสิ้น: §6" + Money.format(total) + " " + currency),
				Component.literal("§7ยอดเงินของคุณ: §f" + Money.format(balance) + " " + currency),
				Component.literal(balance >= total ? "§aกดยืนยันเพื่อลงออเดอร์" : "§cเงินไม่พอสำหรับออเดอร์นี้"))));
		container.setItem(4, icon);

		for (int i = 0; i < OPTIONS.length; i++) {
			int q = OPTIONS[i];
			boolean sel = q == qty;
			container.setItem(OPTION_SLOTS[i], GuiButtons.button(GuiButtons.TAG,
					Component.literal((sel ? "§a§l" : "§e") + "จำนวน " + q),
					List.of(Component.literal("§7รวม: §6" + Money.format(safeTotal(unit, q)) + " " + currency),
							Component.literal("§8[คลิก] ตั้งจำนวนเป็น " + q))));
		}
		container.setItem(16, GuiButtons.button(GuiButtons.MAP,
				Component.literal("§b[ใช้ของที่ถืออยู่]"),
				List.of(Component.literal("§7ดึงไอเท็มจากมือหลักมาตั้งค่าเริ่มต้น"),
						Component.literal(describeHeld(player)))));

		for (int i = 0; i < PRICE_STEPS.length; i++) {
			long step = PRICE_STEPS[i];
			String sign = step > 0 ? "+" : "−";
			long shown = Math.abs(step) / Money.SCALE;
			container.setItem(PRICE_SLOTS[i], GuiButtons.button(GuiButtons.COIN,
					Component.literal("§e" + sign + shown + " " + currency),
					List.of(Component.literal("§7ปรับราคาต่อชิ้น " + sign + shown + " " + currency),
							Component.literal("§8ราคาปัจจุบัน: " + Money.format(unit)))));
		}
		container.setItem(22, GuiButtons.button(GuiButtons.COIN,
				Component.literal("§6ราคา/ชิ้น: " + Money.format(unit) + " " + currency),
				List.of(Component.literal("§7รวมทั้งสิ้น: §6" + Money.format(total) + " " + currency),
						Component.literal("§7เงินจะถูกกันไว้ทันทีที่ลงออเดอร์"))));

		container.setItem(26, GuiButtons.button(GuiButtons.CART,
				Component.literal(balance >= total ? "§a[✔ ยืนยันลงออเดอร์]" : "§8[✔ ยืนยันลงออเดอร์]"),
				List.of(Component.literal("§7ต้องการ §f" + label + " §7x" + qty),
						Component.literal("§7ราคารวม §6" + Money.format(total) + " " + currency),
						Component.literal(balance >= total ? "§7เงินจะถูกกันไว้จนกว่าจะมีคนส่งของ"
								: "§cเงินไม่พอ (มี " + Money.format(balance) + ")"))));

		VirtualChestMenu.open(player, Component.literal("§0ลงออเดอร์: " + label), 3, true, container,
				(slotIndex, button, clickedStack, sp) -> {
					if (slotIndex == 0) {
						open(sp, 0);
						return;
					}
					if (slotIndex == 16) {
						startCreateFromHeld(sp);
						return;
					}
					for (int i = 0; i < OPTION_SLOTS.length; i++) {
						if (slotIndex == OPTION_SLOTS[i]) {
							openCreate(sp, validId, OPTIONS[i], unit);
							return;
						}
					}
					for (int i = 0; i < PRICE_SLOTS.length; i++) {
						if (slotIndex == PRICE_SLOTS[i]) {
							long next = unit + PRICE_STEPS[i];
							if (next < 1) next = 1;
							openCreate(sp, validId, qty, next);
							return;
						}
					}
					if (slotIndex == 26) {
						post(sp, orders, validId, label, qty, unit);
					}
				}, null);
	}

	private static void post(ServerPlayer sp, OrderManager mgr, String itemId, String label, int qty, long unit) {
		OrderManager.CreatePlan plan = new OrderManager.CreatePlan(sp.getUUID().toString(),
				sp.getGameProfile().name(), itemId, label, qty, unit, 0);
		OrderManager.CreateOutcome outcome = mgr.create(plan);
		if (outcome.result() == OrderManager.Result.OK) {
			sp.sendSystemMessage(Component.literal("§a[ออเดอร์] ลงออเดอร์แล้ว: รหัส " + outcome.orderId()
					+ " §7(กันเงิน " + Money.format(safeTotal(unit, qty)) + ")"));
			open(sp, 0);
		} else {
			sp.sendSystemMessage(Component.literal("§cลงออเดอร์ไม่สำเร็จ: " + errorText(outcome.result())));
			openCreate(sp, itemId, qty, unit);
		}
	}

	// ---- helpers ------------------------------------------------------------

	private static long suggestPrice(String itemId) {
		ClaimMap cm = ClaimMap.instance();
		if (cm != null && cm.prices() != null) {
			var sell = cm.prices().sellPrice(itemId);
			if (sell.isPresent() && sell.getAsLong() > 0) return sell.getAsLong();
			var buy = cm.prices().buyPrice(itemId);
			if (buy.isPresent() && buy.getAsLong() > 0) return buy.getAsLong();
		}
		return Money.SCALE; // 1.00 shown when nothing is priced yet
	}

	private static long safeTotal(long unit, int qty) {
		try {
			return Math.multiplyExact(unit, (long) qty);
		} catch (ArithmeticException e) {
			return Long.MAX_VALUE;
		}
	}

	private static int countInInventory(ServerPlayer player, String itemId) {
		int count = 0;
		for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
			ItemStack s = player.getInventory().getItem(i);
			if (s != null && !s.isEmpty() && ItemCodecs.idOf(s).equals(itemId)) count += s.getCount();
		}
		return count;
	}

	/** Removes {@code need} units of {@code itemId}, returning the delivered stacks. */
	private static List<OrderManager.Delivery> takeItems(ServerPlayer player, String itemId, int need) {
		var access = player.level().registryAccess();
		List<OrderManager.Delivery> out = new ArrayList<>();
		int left = need;
		for (int i = 0; i < player.getInventory().getContainerSize() && left > 0; i++) {
			ItemStack s = player.getInventory().getItem(i);
			if (s == null || s.isEmpty() || !ItemCodecs.idOf(s).equals(itemId)) continue;
			int take = Math.min(left, s.getCount());
			ItemStack part = s.copyWithCount(take);
			out.add(new OrderManager.Delivery(ItemCodecs.encode(part, access), itemId, take,
					part.getHoverName().getString()));
			left -= take;
			ItemStack rest = s.copyWithCount(s.getCount() - take);
			player.getInventory().setItem(i, rest.isEmpty() ? ItemStack.EMPTY : rest);
		}
		if (left > 0) {
			giveBack(player, out);
			return null;
		}
		player.getInventory().setChanged();
		return out;
	}

	private static void giveBack(ServerPlayer player, List<OrderManager.Delivery> deliveries) {
		var access = player.level().registryAccess();
		for (OrderManager.Delivery d : deliveries) {
			ItemCodecs.decode(d.itemJson(), access).ifPresent(stack -> {
				if (!player.getInventory().add(stack) && player.level() instanceof net.minecraft.server.level.ServerLevel sl) {
					player.spawnAtLocation(sl, stack, 0.5f);
				}
			});
		}
		player.getInventory().setChanged();
	}

	private static ItemStack stackFor(String itemId) {
		try {
			var item = BuiltInRegistries.ITEM.getValue(Identifier.parse(itemId));
			if (item != null && item != Items.AIR) return new ItemStack(item);
		} catch (Exception ignored) {
		}
		return new ItemStack(Items.PAPER);
	}

	private static String describeHeld(ServerPlayer player) {
		ItemStack held = player.getMainHandItem();
		if (held == null || held.isEmpty()) return "§7(มือหลักว่างเปล่า)";
		return "§7ในมือ: §f" + held.getHoverName().getString() + " x" + held.getCount();
	}

	private static String timeLeft(long expiresAt) {
		long ms = expiresAt - System.currentTimeMillis();
		if (ms <= 0) return "หมดอายุแล้ว";
		long m = ms / 60_000L;
		long h = m / 60L;
		long d = h / 24L;
		if (d > 0) return d + " วัน " + (h % 24) + " ชม.";
		if (h > 0) return h + " ชม. " + (m % 60) + " นาที";
		return Math.max(1, m) + " นาที";
	}

	private static String safe(String s) {
		return s == null || s.isBlank() ? "ผู้เล่น" : s;
	}

	private static String errorText(OrderManager.Result result) {
		return switch (result) {
			case NOT_FOUND -> "ไม่พบออเดอร์นี้";
			case CLOSED -> "ออเดอร์นี้ปิดไปแล้ว";
			case OWN_ORDER -> "เป็นออเดอร์ของคุณเอง (กดเพื่อยกเลิกได้)";
			case INSUFFICIENT -> "เงินในบัญชีของคุณไม่พอ";
			case FROZEN -> "บัญชีการเงินของคุณถูกระงับ";
			case DISABLED -> "ระบบออเดอร์ถูกปิดชั่วคราว";
			case LIMIT_REACHED -> "มีออเดอร์เปิดค้างเยอะเกินไป ลองปิดบางใบก่อน";
			case ITEM_MISMATCH -> "จำนวน/ชนิดของที่ส่งไม่ตรงกับออเดอร์";
			case MAILBOX_FULL -> "กล่องรับของของผู้ลงเต็ม";
			case BAD_REQUEST -> "ข้อมูลไม่ถูกต้อง";
			default -> "เกิดข้อผิดพลาด (" + result + ")";
		};
	}
}
