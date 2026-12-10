package studio.timeandtime.claimmap;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;

import java.text.SimpleDateFormat;
import java.util.*;

public final class HomeGui {
	private static final SimpleDateFormat DATE_FORMAT = new SimpleDateFormat("yyyy-MM-dd HH:mm");
	/** 5 slots centered on row 2 (2 empty slots on left, 2 on right). */
	private static final int[] HOME_SLOTS = {11, 12, 13, 14, 15};

	private HomeGui() {}

	public static void open(ServerPlayer player, HomeManager homeManager, ClaimMapConfig config, TeleportManager teleports) {
		String dimId = HomeManager.dimensionId(player.level());
		String dimLabel = HomeManager.dimensionLabel(dimId);
		Map<String, HomeManager.HomeEntry> homes = homeManager != null
				? homeManager.getHomes(player.getUUID(), dimId)
				: Collections.emptyMap();
		SimpleContainer container = new SimpleContainer(27);

		int count = homes.size();
		long nextCost = homeManager != null ? homeManager.nextHomeCost(player.getUUID(), dimId, config) : 0L;
		boolean full = count >= HomeManager.MAX_HOMES;
		String currency = config != null ? config.currencyName : "";
		String priceLine;
		if (full) {
			priceLine = "§c§lเต็มแล้ว §7(ครบ " + HomeManager.MAX_HOMES + " หลัง)";
		} else if (nextCost <= 0L) {
			priceLine = "§eช่องถัดไป: §aฟรี";
		} else {
			priceLine = "§eช่องถัดไป: §6" + Money.format(Money.fromEria(nextCost), currency);
		}

		// Header Banner (Slot 4)
		ItemStack banner = GuiButtons.button(
				GuiButtons.BRAND,
				Component.literal("§6§lระบบจุดเซฟบ้าน §e(Homes)"),
				List.of(
						Component.literal("§7มิติ: §f" + dimLabel),
						Component.literal("§eจำนวนบ้านที่เซฟไว้: §f" + count + "§7/" + HomeManager.MAX_HOMES),
						Component.literal(priceLine),
						Component.literal("§7--------------------------------"),
						Component.literal(priceList(dimId, currency)),
						Component.literal("§fพิมพ์ §a/sethome <ชื่อ> §fเพื่อบันทึกบ้าน ณ จุดที่ยืน"),
						Component.literal("§7บ้านของแต่ละมิติแยกกัน (main / nether / end)"),
						Component.literal("§cหมายเหตุ: การลบบ้านจะไม่คืนเงิน")
				)
		);
		container.setItem(4, banner);

		List<HomeManager.HomeEntry> list = new ArrayList<>(homes.values());
		Map<Integer, HomeManager.HomeEntry> slotMap = new HashMap<>();

		for (int i = 0; i < HOME_SLOTS.length; i++) {
			int slot = HOME_SLOTS[i];
			if (i < list.size()) {
				HomeManager.HomeEntry h = list.get(i);
				slotMap.put(slot, h);
				String friendlyWorld = h.world.replace("minecraft:", "");
				String timeStr = h.createdAt > 0 ? DATE_FORMAT.format(new Date(h.createdAt)) : "-";
				ItemStack item = GuiButtons.button(
						GuiButtons.WARP,
						Component.literal("§e§l#" + (i + 1) + " บ้าน: §6" + h.name),
						List.of(
								Component.literal("§7โลก: §f" + friendlyWorld),
								Component.literal("§7พิกัด: §fX: " + (int) h.x + ", Y: " + (int) h.y + ", Z: " + (int) h.z),
								Component.literal("§7บันทึกเมื่อ: §8" + timeStr),
								Component.literal("§7--------------------------------"),
								Component.literal("§a[คลิกซ้าย] §7วาร์ปไปบ้านนี้ §e(รอ 5 วินาที)"),
								Component.literal("§c[คลิกขวา] §7ลบจุดเซฟบ้านนี้ §c(ไม่คืนเงิน)")
						)
				);
				container.setItem(slot, item);
			} else {
				long slotCost = HomeManager.costAt(dimId, i);
				String costLabel = slotCost <= 0L ? "§aฟรี" : "§6" + Money.format(Money.fromEria(slotCost), currency);
				ItemStack emptySlot = GuiButtons.button(
						GuiButtons.HELP,
						Component.literal("§7ช่องบ้าน #" + (i + 1) + " §8(ว่าง)"),
						List.of(
								Component.literal("§eค่าเปิดช่องนี้: " + costLabel),
								Component.literal("§7พิมพ์ §a/sethome <ชื่อ> §7เพื่อใช้งาน")
						)
				);
				container.setItem(slot, emptySlot);
			}
		}

		VirtualChestMenu.open(
				player,
				Component.literal("§0จุดเซฟบ้าน — " + dimLabel),
				3,
				true,
				container,
				(slotIndex, button, input, sp) -> {
					HomeManager.HomeEntry clickedHome = slotMap.get(slotIndex);
					if (clickedHome != null) {
						if (button == 0) { // Left click: teleport
							sp.closeContainer();
							if (teleports != null) {
								teleports.startWarmup(sp, Component.literal("บ้าน " + clickedHome.name),
										() -> homeManager.teleport(sp, clickedHome));
							} else {
								homeManager.teleport(sp, clickedHome);
							}
						} else if (button == 1) { // Right click: delete (no refund)
							homeManager.deleteHome(sp.getUUID(), dimId, clickedHome.name);
							sp.sendSystemMessage(Component.literal("§6[Home] §eลบจุดเซฟบ้าน §f" + clickedHome.name + " §eเรียบร้อยแล้ว §7(ไม่คืนเงิน)"));
							open(sp, homeManager, config, teleports);
						}
					}
				},
				null
		);
	}

	private static String priceList(String dimId, String currency) {
		long[] costs = HomeManager.costsFor(dimId);
		StringBuilder sb = new StringBuilder("§7ราคาช่อง: ");
		for (int i = 0; i < costs.length; i++) {
			if (i > 0) sb.append(" §7| ");
			if (costs[i] <= 0L) {
				sb.append("§a").append(i + 1).append("=ฟรี");
			} else {
				sb.append("§e").append(i + 1).append("=§6")
						.append(Money.format(Money.fromEria(costs[i]), currency));
			}
		}
		return sb.toString();
	}
}