package studio.timeandtime.claimmap.world;

import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import studio.timeandtime.claimmap.ClaimMapConfig;
import studio.timeandtime.claimmap.GuiButtons;
import studio.timeandtime.claimmap.VirtualChestMenu;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /wo} — a chest GUI that lists every world discovered under
 * {@code worlds/} and warps to the one that is clicked.
 *
 * <p>Worlds are added to the list automatically: the world manager scans the
 * {@code worlds/} folder on startup and {@code /wo scan} (or the refresh button)
 * re-scans on demand, so a newly created world shows up without any edit.
 *
 * <p>Because a chest GUI cannot take typed text, search is done through the
 * command: {@code /wo <คำค้น>} filters the list. The GUI also holds a search
 * button that reminds the player of the syntax.
 */
public final class WorldSelectGui {
	private static final int PAGE_SIZE = 36;
	private static final int FIRST_SLOT = 9;
	private static final int PREV_SLOT = 48;
	private static final int NEXT_SLOT = 50;
	private static final int SEARCH_SLOT = 45;
	private static final int SCAN_SLOT = 47;

	private static final String MAIN_SENTINEL = WorldManager.MAIN_WORLD_NAME;

	private WorldSelectGui() {
	}

	public static void open(ServerPlayer player, WorldManager wm, ClaimMapConfig config, String query, int offset) {
		if (player == null || wm == null) return;
		String search = query == null ? "" : query.trim();

		List<WorldManager.WorldInfo> all = visibleWorlds(wm);
		List<WorldManager.WorldInfo> worlds = filter(all, search);

		int pageCount = Math.max(1, (worlds.size() + PAGE_SIZE - 1) / PAGE_SIZE);
		int start = Math.max(0, Math.min(offset, (pageCount - 1) * PAGE_SIZE));
		int end = Math.min(worlds.size(), start + PAGE_SIZE);

		SimpleContainer container = new SimpleContainer(54);
		container.setItem(4, header(wm, all.size(), worlds.size(), search, start / PAGE_SIZE + 1, pageCount));

		for (int i = start; i < end; i++) {
			container.setItem(FIRST_SLOT + (i - start), entry(player, worlds.get(i)));
		}

		container.setItem(SEARCH_SLOT, searchButton(search));
		container.setItem(SCAN_SLOT, scanButton());

		if (start > 0) {
			container.setItem(PREV_SLOT, GuiButtons.button(GuiButtons.BACK,
					Component.literal("§e§l← หน้าก่อน"),
					List.of(Component.literal("§7กลับไปหน้า " + (start / PAGE_SIZE)))));
		}
		if (end < worlds.size()) {
			container.setItem(NEXT_SLOT, GuiButtons.button(GuiButtons.NEXT,
					Component.literal("§e§lหน้าถัดไป →"),
					List.of(Component.literal("§7ไปหน้า " + (start / PAGE_SIZE + 2)))));
		}

		VirtualChestMenu.open(
				player,
				Component.literal("§8เลือกโลกที่จะวาร์ป"),
				6,
				true,
				container,
				(slotIndex, mouseButton, input, sp) -> {
					if (slotIndex >= FIRST_SLOT && slotIndex < FIRST_SLOT + PAGE_SIZE) {
						int index = start + (slotIndex - FIRST_SLOT);
						if (index < worlds.size()) {
							teleport(sp, wm, worlds.get(index).name());
						}
					} else if (slotIndex == SEARCH_SLOT) {
						sp.closeContainer();
						sp.sendSystemMessage(Component.literal(
								"§e[ค้นหาโลก] พิมพ์ §f/wo <คำค้น> §eเช่น §f/wo find §eหรือ §f/wo lobby"));
					} else if (slotIndex == SCAN_SLOT) {
						scanAndReopen(sp, wm, config, search);
					} else if (slotIndex == PREV_SLOT && start > 0) {
						open(sp, wm, config, search, start - PAGE_SIZE);
					} else if (slotIndex == NEXT_SLOT && end < worlds.size()) {
						open(sp, wm, config, search, start + PAGE_SIZE);
					}
				},
				null
		);
	}

	/** Chat listing used by the console, which cannot open a chest GUI. */
	public static List<Component> textList(WorldManager wm, String query) {
		List<Component> out = new ArrayList<>();
		if (wm == null) {
			out.add(Component.literal("§cระบบโลกยังไม่พร้อม"));
			return out;
		}
		String search = query == null ? "" : query.trim();
		List<WorldManager.WorldInfo> worlds = filter(visibleWorlds(wm), search);
		out.add(Component.literal("§6=== โลกทั้งหมด" + (search.isEmpty() ? "" : " (ค้นหา: " + search + ")") + " ==="));
		if (worlds.isEmpty()) {
			out.add(Component.literal("§7ไม่พบโลกที่ตรงกับการค้นหา"));
			return out;
		}
		for (WorldManager.WorldInfo world : worlds) {
			out.add(Component.literal("§e" + world.name() + " §7| " + stateText(world)
					+ " §7| ผู้เล่น " + world.players()
					+ (world.commandAvailable() ? " §7| §a/" + world.name() : "")));
		}
		out.add(Component.literal("§7พิมพ์ §f/wo <คำค้น> §7เพื่อกรอง หรือคลิกใน GUI เพื่อวาร์ป"));
		return out;
	}

	private static List<WorldManager.WorldInfo> visibleWorlds(WorldManager wm) {
		List<WorldManager.WorldInfo> out = new ArrayList<>();
		// The main (overworld) world always leads the list.
		out.add(wm.mainWorldInfo());
		for (WorldManager.WorldInfo info : wm.snapshot()) {
			if (info.present()) out.add(info);
		}
		return out;
	}

	private static List<WorldManager.WorldInfo> filter(List<WorldManager.WorldInfo> worlds, String query) {
		List<WorldManager.WorldInfo> out = new ArrayList<>();
		String needle = query == null ? "" : query.toLowerCase(Locale.ROOT).trim();
		for (WorldManager.WorldInfo info : worlds) {
			// The main world is always offered, no matter what is being searched.
			if (MAIN_SENTINEL.equals(info.name()) || needle.isEmpty()
					|| info.name().toLowerCase(Locale.ROOT).contains(needle)) {
				out.add(info);
			}
		}
		return out;
	}

	private static void teleport(ServerPlayer player, WorldManager wm, String worldName) {
		// Always close the world-select screen before starting the warp. The
		// client only drops back to the game when it receives the container
		// close packet; without it the chest screen stays open after a /wo warp.
		player.closeContainer();
		if (MAIN_SENTINEL.equals(worldName)) {
			wm.teleportToMainWorld(player);
			return;
		}
		try {
			wm.teleport(worldName, player.getScoreboardName());
			player.sendSystemMessage(Component.literal("§a[wo] วาร์ปไปโลก §f" + worldName + " §aแล้ว"));
		} catch (Exception e) {
			player.sendSystemMessage(Component.literal("§c[wo] วาร์ปไม่สำเร็จ: " + e.getMessage()));
		}
	}

	private static void scanAndReopen(ServerPlayer player, WorldManager wm, ClaimMapConfig config, String search) {
		int before = visibleWorlds(wm).size();
		try {
			wm.scanNow();
		} catch (Exception e) {
			player.sendSystemMessage(Component.literal("§c[wo] สแกนโลกไม่สำเร็จ: " + e.getMessage()));
		}
		int after = visibleWorlds(wm).size();
		player.sendSystemMessage(Component.literal(after > before
				? "§a[wo] พบโลกใหม่ " + (after - before) + " โลก (รวม " + after + ")"
				: "§e[wo] สแกนแล้ว ไม่พบโลกใหม่ (รวม " + after + " โลก)"));
		open(player, wm, config, search, 0);
	}

	private static ItemStack header(WorldManager wm, int total, int shown, String search, int current, int pageCount) {
		ItemStack stack = new ItemStack(Items.COMPASS);
		stack.set(DataComponents.CUSTOM_NAME, Component.literal("§6§lเลือกโลกที่จะวาร์ป"));
		List<Component> lore = new ArrayList<>();
		lore.add(Component.literal("§7โลกที่พบทั้งหมด: §f" + total));
		if (!search.isEmpty()) {
			lore.add(Component.literal("§7กำลังค้นหา: §e" + search));
			lore.add(Component.literal("§7ผลลัพธ์: §f" + shown));
		} else {
			lore.add(Component.literal("§7แสดง: §f" + shown));
		}
		lore.add(Component.literal("§7หน้า §f" + current + "§7/§f" + pageCount));
		lore.add(Component.literal("§8————————————————"));
		lore.add(Component.literal("§8คลิกที่โลกเพื่อวาร์ปทันที"));
		stack.set(DataComponents.LORE, new ItemLore(lore));
		return stack;
	}

	private static ItemStack entry(ServerPlayer player, WorldManager.WorldInfo info) {
		boolean main = MAIN_SENTINEL.equals(info.name());
		boolean here = main
				? player.level().dimension().identifier().getPath().equalsIgnoreCase("overworld")
				: player.level().dimension().identifier().getPath().equalsIgnoreCase(info.name());
		ItemStack stack = new ItemStack(main ? Items.GRASS_BLOCK : Items.FILLED_MAP);
		String label = main ? "main §7(โลกหลัก/Overworld)" : info.name();
		stack.set(DataComponents.CUSTOM_NAME, Component.literal(
				(here ? "§a▶ " : "§e") + label + (here ? " §7(โลกที่คุณอยู่)" : "")));
		List<Component> lore = new ArrayList<>();
		lore.add(Component.literal("§7สถานะ: §f" + stateText(info)));
		lore.add(Component.literal("§7ผู้เล่นในโลก: §f" + info.players()));
		if (info.commandAvailable()) {
			lore.add(Component.literal("§7คําสั่งลัด: §a/" + info.name()));
		}
		if (info.error() != null && !info.error().isBlank()) {
			lore.add(Component.literal("§cปัญหา: " + info.error()));
		}
		lore.add(Component.literal("§8————————————————"));
		lore.add(Component.literal(here ? "§7คุณอยู่โลกนี้แล้ว" : "§b[คลิก] วาร์ปไปโลกนี้"));
		stack.set(DataComponents.LORE, new ItemLore(lore));
		return stack;
	}

	private static ItemStack searchButton(String search) {
		ItemStack stack = new ItemStack(Items.PAPER);
		stack.set(DataComponents.CUSTOM_NAME, Component.literal("§e§lค้นหาโลก"));
		List<Component> lore = new ArrayList<>();
		lore.add(Component.literal("§7พิมพ์ §f/wo <คำค้น> §7เพื่อกรองชื่อโลก"));
		lore.add(Component.literal("§7ตัวอย่าง: §f/wo find§7, §f/wo lobby"));
		if (!search.isEmpty()) {
			lore.add(Component.literal("§7ตอนนี้กรองด้วย: §e" + search));
		}
		stack.set(DataComponents.LORE, new ItemLore(lore));
		return stack;
	}

	private static ItemStack scanButton() {
		ItemStack stack = new ItemStack(Items.ENDER_EYE);
		stack.set(DataComponents.CUSTOM_NAME, Component.literal("§b§lสแกนหาโลกใหม่"));
		stack.set(DataComponents.LORE, new ItemLore(List.of(
				Component.literal("§7ค้นหาโฟลเดอร์โลกใน §fworlds/ §7ใหม่ทันที"),
				Component.literal("§7โลกที่สร้างเพิ่มจะถูกเพิ่มเข้ารายการอัตโนมัติ"),
				Component.literal("§b[คลิก] สแกนและรีเฟรชรายการ"))));
		return stack;
	}

	private static String stateText(WorldManager.WorldInfo info) {
		if (info.error() != null && !info.error().isBlank()) return "ผิดพลาด";
		return info.loaded() ? "โหลดอยู่" : "ยังไม่โหลด";
	}
}
