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
import java.util.Comparator;
import java.util.List;

/**
 * Reached from the {@code /map} screen: a paginated list of the claim cells the
 * player <b>owns</b>. Clicking a cell opens the same detail screen used by the
 * map ({@link ClaimMapGui#openCellDetail}), so claiming, PvP, warp and auctions
 * all behave identically from either entry point.
 */
public final class ClaimListGui {
	private static final int PAGE_SIZE = 36;
	private static final int FIRST_SLOT = 9;
	private static final int PREV_SLOT = 45;
	private static final int BACK_SLOT = 48;
	private static final int PAGE_SLOT = 49;
	private static final int NEXT_SLOT = 53;

	private ClaimListGui() {
	}

	private static ItemStack itemById(String id) {
		var item = BuiltInRegistries.ITEM.getValue(Identifier.parse(id));
		return item != null ? new ItemStack(item) : new ItemStack(Items.PAPER);
	}

	public static void open(ServerPlayer player, RegionManager regions, ClaimMapConfig config,
							EconomyManager economy, int page) {
		if (player == null || regions == null || config == null) return;
		String myUuid = player.getUUID().toString();

		List<RegionManager.CellData> owned = new ArrayList<>();
		for (RegionManager.CellData cell : regions.cellsAccessibleBy(myUuid)) {
			if (cell.isOwner(myUuid)) owned.add(cell);
		}
		owned.sort(Comparator.comparing((RegionManager.CellData c) -> c.id));

		int pageCount = Math.max(1, (owned.size() + PAGE_SIZE - 1) / PAGE_SIZE);
		int current = Math.max(0, Math.min(page, pageCount - 1));
		int start = current * PAGE_SIZE;
		int end = Math.min(owned.size(), start + PAGE_SIZE);

		SimpleContainer container = new SimpleContainer(54);
		container.setItem(4, GuiButtons.button(
				GuiButtons.MAP,
				Component.literal("§6§lเขตที่ดินของคุณ (Owned Claims)"),
				List.of(
						Component.literal("§7แสดงเฉพาะเขตที่คุณเป็นเจ้าของ"),
						Component.literal("§eถือครอง: §f" + owned.size() + " §7เขต"),
						Component.literal("§eหน้า: §f" + (current + 1) + "§7/§f" + pageCount),
						Component.literal("§8————————————————"),
						Component.literal("§b[คลิกซ้าย] เปิดรายละเอียดเขต"),
						Component.literal("§7กดปุ่ม Esc เพื่อปิดหน้าต่าง")
				)));

		if (owned.isEmpty()) {
			container.setItem(22, GuiButtons.button(
					GuiButtons.HELP,
					Component.literal("§cคุณยังไม่มีเขตที่ดิน"),
					List.of(
							Component.literal("§7คุณยังไม่เคยจองเขตที่ดิน"),
							Component.literal("§7กลับไปที่แผนที่แล้วคลิกช่องว่างเพื่อจอง")
					)));
		} else {
			for (int i = start; i < end; i++) {
				container.setItem(FIRST_SLOT + (i - start), entry(owned.get(i), config));
			}
		}

		if (current > 0) {
			container.setItem(PREV_SLOT, GuiButtons.button(
					GuiButtons.BACK,
					Component.literal("§e§l← หน้าก่อน"),
					List.of(Component.literal("§7กลับไปหน้า " + current))));
		}
		container.setItem(PAGE_SLOT, GuiButtons.button(
				GuiButtons.PARCEL,
				Component.literal("§e§lหน้า " + (current + 1) + "§7/§f" + pageCount),
				List.of(Component.literal("§7เขตทั้งหมดของคุณ: §f" + owned.size() + " §7แห่ง"))));
		if (end < owned.size()) {
			container.setItem(NEXT_SLOT, GuiButtons.button(
					GuiButtons.NEXT,
					Component.literal("§e§lหน้าถัดไป →"),
					List.of(Component.literal("§7ไปหน้า " + (current + 2)))));
		}
		container.setItem(BACK_SLOT, GuiButtons.button(
				GuiButtons.BACK,
				Component.literal("§e< กลับไปยังแผนที่"),
				List.of()));

		int returnCx = Math.floorDiv(player.getBlockX(), config.cellSize);
		int returnCz = Math.floorDiv(player.getBlockZ(), config.cellSize);

		VirtualChestMenu.open(
				player,
				Component.literal("§0เขตที่ดินของคุณ (Owned Claims)"),
				6,
				true,
				container,
				(slotIndex, mouseButton, input, sp) -> {
					if (slotIndex >= FIRST_SLOT && slotIndex < FIRST_SLOT + PAGE_SIZE) {
						int index = start + (slotIndex - FIRST_SLOT);
						if (index < end) {
							ClaimMapGui.openCellDetail(sp, owned.get(index), regions, config, economy, returnCx, returnCz);
						}
					} else if (slotIndex == PREV_SLOT && current > 0) {
						open(sp, regions, config, economy, current - 1);
					} else if (slotIndex == NEXT_SLOT && end < owned.size()) {
						open(sp, regions, config, economy, current + 1);
					} else if (slotIndex == BACK_SLOT) {
						ClaimMapGui.open(sp, regions, config, economy, returnCx, returnCz);
					}
				},
				null);
	}

	private static ItemStack entry(RegionManager.CellData cell, ClaimMapConfig config) {
		ItemStack stack = itemById("minecraft:lime_stained_glass_pane");
		String world = cell.id.startsWith("nether:") ? "§cNether"
				: cell.id.startsWith("end:") ? "§dThe End" : "§aOverworld";
		stack.set(DataComponents.CUSTOM_NAME, Component.literal("§a[เขตของคุณ] " + cell.id));
		List<Component> lore = new ArrayList<>();
		lore.add(Component.literal("§7โลก: " + world));
		lore.add(Component.literal("§7พิกัด X: §f" + (cell.cx * config.cellSize)
				+ "§7..§f" + (cell.cx * config.cellSize + config.cellSize - 1)));
		lore.add(Component.literal("§7พิกัด Z: §f" + (cell.cz * config.cellSize)
				+ "§7..§f" + (cell.cz * config.cellSize + config.cellSize - 1)));
		lore.add(Component.literal("§eสมาชิก: §7" + (cell.members == null || cell.members.isEmpty()
				? "ไม่มี" : cell.members.size() + " คน")));
		lore.add(Component.literal("§ePvP: " + (cell.pvp ? "§aเปิด" : "§cปิด")));
		lore.add(Component.literal("§8————————————————"));
		lore.add(Component.literal("§b[คลิกซ้าย] เปิดรายละเอียดเขต"));
		stack.set(DataComponents.LORE, new ItemLore(lore));
		return stack;
	}
}
