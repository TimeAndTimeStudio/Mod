package studio.timeandtime.claimmap;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.StatType;
import net.minecraft.stats.Stats;
import net.minecraft.stats.StatsCounter;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.storage.LevelResource;
import studio.timeandtime.claimmap.skin.SkinRestorerService;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * {@code /sb} — a leaderboard chest GUI with two rows of tabs.
 *
 * <p>Most tabs rank every known player by a vanilla statistic (deaths, distance
 * travelled, blocks mined, mobs killed, …), so offline players are included by
 * walking their saved stats file. A few tabs come from the server's own data:
 * economy balance from {@link EconomyManager}, playtime from
 * {@code PlaytimeStore} and items sold from {@link SalesTracker#playerTotals()}.
 *
 * <p>Tab layout: the 13 pages are spread across the top row of the chest (slots
 * 0–3 and 5–8, flanking the header at slot 4) and the bottom row (slots 45–49).
 */
public final class ScoreboardGui {
	// ---- pages (the int values are the public API used by commands) ---------
	public static final int PAGE_DEATHS = 0;
	public static final int PAGE_MONEY = 1;
	public static final int PAGE_SALES = 2;
	public static final int PAGE_PLAYTIME = 3;
	public static final int PAGE_TRAVEL = 4;
	/** Backwards-compatible alias: the old "walked" page is now "travel". */
	public static final int PAGE_WALKED = PAGE_TRAVEL;
	public static final int PAGE_MINING = 5;
	public static final int PAGE_MOBS = 6;
	public static final int PAGE_PVP = 7;
	public static final int PAGE_FISH = 8;
	public static final int PAGE_CRAFTED = 9;
	public static final int PAGE_BROKEN = 10;
	public static final int PAGE_BRED = 11;
	public static final int PAGE_TRADED = 12;
	/** Block placements counted by our own tracker (vanilla has no such stat). */
	public static final int PAGE_PLACED = 13;

	private static final int PAGE_COUNT = 14;

	private static final int PAGE_SIZE = 36;
	private static final int FIRST_SLOT = 9;
	private static final int PREV_SLOT = 50;
	private static final int NEXT_SLOT = 52;

	/** Slots holding the tab buttons: row 0 (flanking the header) + row 5. */
	private static final int[] TAB_SLOTS = {
			0, 1, 2, 3, 5, 6, 7, 8, 45, 46, 47, 48, 49, 51
	};

	private static final String[] NAMES = {
			"จำนวนการตาย",
			"เงินคงเหลือ",
			"จำนวนการขาย (ชิ้น)",
			"เวลาเล่น (ชั่วโมง)",
			"การเดินทาง (ไม่รวมวาป)",
			"การขุด/ทำลาย",
			"มอนที่สังหาร",
			"PvP (สังหารผู้เล่น)",
			"ปลาที่ตกได้",
			"คราฟต์ไอเทม",
			"เครื่องมือพัง",
			"เพาะพันธุ์สัตว์",
			"ค้าขายกับชาวบ้าน",
			"วางบล็อก"
	};

	private static final String[] COLORS = {
			"§c", "§a", "§d", "§e", "§b", "§8", "§4", "§c", "§3", "§6", "§7", "§2", "§5", "§9"
	};

	private static final Item[] ICONS = {
			Items.SKELETON_SKULL,
			Items.GOLD_INGOT,
			Items.EMERALD,
			Items.CLOCK,
			Items.IRON_BOOTS,
			Items.DIAMOND_PICKAXE,
			Items.IRON_SWORD,
			Items.SHIELD,
			Items.FISHING_ROD,
			Items.CRAFTING_TABLE,
			Items.ANVIL,
			Items.WHEAT,
			Items.EMERALD,
			Items.BRICKS
	};

	/** Vanilla distance stats summed for the "travel" page (warp is never counted). */
	private static final List<Identifier> TRAVEL_STATS = List.of(
			Stats.WALK_ONE_CM, Stats.SPRINT_ONE_CM, Stats.CROUCH_ONE_CM,
			Stats.SWIM_ONE_CM, Stats.BOAT_ONE_CM, Stats.MINECART_ONE_CM,
			Stats.NAUTILUS_ONE_CM, Stats.FLY_ONE_CM, Stats.AVIATE_ONE_CM,
			Stats.HAPPY_GHAST_ONE_CM, Stats.HORSE_ONE_CM, Stats.PIG_ONE_CM,
			Stats.STRIDER_ONE_CM, Stats.CLIMB_ONE_CM, Stats.WALK_ON_WATER_ONE_CM,
			Stats.WALK_UNDER_WATER_ONE_CM
	);

	private ScoreboardGui() {
	}

	public record Entry(UUID uuid, String name, long value, long coins) {
	}

	/** A vanilla statistic that can be read from a live player or a saved file. */
	private enum Metric {
		DEATHS, MOB_KILLS, PLAYER_KILLS, FISH_CAUGHT, ANIMALS_BRED, TRADED_WITH_VILLAGER,
		BLOCK_MINED, ITEM_CRAFTED, ITEM_BROKEN
	}

	public static int normalizePage(int page) {
		return page >= 0 && page < PAGE_COUNT ? page : PAGE_DEATHS;
	}

	public static String pageName(int page) {
		return NAMES[normalizePage(page)];
	}

	public static void open(ServerPlayer player, AccountManager accounts, EconomyManager economy,
			ClaimMapConfig config, SalesTracker sales, int page, int offset) {
		if (player == null) return;
		MinecraftServer server = ClaimMap.getServer();
		if (server == null) return;

		int activePage = normalizePage(page);
		String currency = currency(config);
		List<Entry> rows = collect(server, accounts, economy, sales, activePage);

		int pageCount = Math.max(1, (rows.size() + PAGE_SIZE - 1) / PAGE_SIZE);
		int start = Math.max(0, Math.min(offset, (pageCount - 1) * PAGE_SIZE));
		int end = Math.min(rows.size(), start + PAGE_SIZE);

		SimpleContainer container = new SimpleContainer(54);

		container.setItem(4, header(activePage, rows.size(), start / PAGE_SIZE + 1, pageCount));

		for (int i = start; i < end; i++) {
			container.setItem(FIRST_SLOT + (i - start), entry(rows.get(i), i + 1, activePage, currency));
		}

		for (int p = 0; p < PAGE_COUNT; p++) {
			container.setItem(TAB_SLOTS[p], tabButton(
					COLORS[p] + "§l" + NAMES[p], activePage == p, tabLore(p), ICONS[p]));
		}

		if (start > 0) {
			container.setItem(PREV_SLOT, GuiButtons.button(GuiButtons.BACK,
					Component.literal("§e§l← หน้าก่อน"),
					List.of(Component.literal("§7กลับไปหน้า " + (start / PAGE_SIZE)))));
		}
		if (end < rows.size()) {
			container.setItem(NEXT_SLOT, GuiButtons.button(GuiButtons.NEXT,
					Component.literal("§e§lหน้าถัดไป →"),
					List.of(Component.literal("§7ไปหน้า " + (start / PAGE_SIZE + 2)))));
		}
		VirtualChestMenu.open(
				player,
				Component.literal("§8กระดานคะแนน (Scoreboard)"),
				6,
				true,
				container,
				(slotIndex, button, input, sp) -> {
					int tabPage = pageForSlot(slotIndex);
					if (tabPage >= 0) {
						open(sp, accounts, economy, config, sales, tabPage, 0);
					} else if (slotIndex == PREV_SLOT && start > 0) {
						open(sp, accounts, economy, config, sales, activePage, start - PAGE_SIZE);
					} else if (slotIndex == NEXT_SLOT && end < rows.size()) {
						open(sp, accounts, economy, config, sales, activePage, start + PAGE_SIZE);
					}
				},
				null
		);
	}

	private static int pageForSlot(int slot) {
		for (int p = 0; p < PAGE_COUNT; p++) {
			if (TAB_SLOTS[p] == slot) return p;
		}
		return -1;
	}

	/** Chat fallback used by the console, which cannot open a chest GUI. */
	public static List<Component> textRanking(AccountManager accounts, EconomyManager economy,
			ClaimMapConfig config, SalesTracker sales, int page) {
		List<Component> out = new ArrayList<>();
		MinecraftServer server = ClaimMap.getServer();
		if (server == null) {
			out.add(Component.literal("§cยังไม่มีข้อมูลเซิร์ฟเวอร์"));
			return out;
		}
		int activePage = normalizePage(page);
		String currency = currency(config);
		List<Entry> rows = collect(server, accounts, economy, sales, activePage);
		out.add(Component.literal("§6=== กระดานคะแนน: " + pageName(activePage) + " ==="));
		if (rows.isEmpty()) {
			out.add(Component.literal("§7ยังไม่มีข้อมูลผู้เล่น"));
			return out;
		}
		int limit = Math.min(15, rows.size());
		for (int i = 0; i < limit; i++) {
			Entry row = rows.get(i);
			out.add(Component.literal("§e#" + (i + 1) + " §f" + row.name() + " §7- §a"
					+ valueText(activePage, row, currency)));
		}
		if (rows.size() > limit) {
			out.add(Component.literal("§7... และอีก " + (rows.size() - limit) + " คน"));
		}
		return out;
	}

	/**
	 * Shared ranking used by the in-game pages and the {@code /sb} command.
	 * {@code limit <= 0} returns every player.
	 */
	public static List<Entry> ranking(AccountManager accounts, EconomyManager economy,
			ClaimMapConfig config, SalesTracker sales, int page, int limit) {
		MinecraftServer server = ClaimMap.getServer();
		if (server == null) return List.of();
		List<Entry> rows = collect(server, accounts, economy, sales, normalizePage(page));
		if (limit > 0 && rows.size() > limit) {
			return new ArrayList<>(rows.subList(0, limit));
		}
		return rows;
	}

	/** Human readable value for one ranking row (no coordinates). */
	public static String valueText(int page, Entry row, String currency) {
		return switch (normalizePage(page)) {
			case PAGE_MONEY -> Money.format(row.value()) + " " + currency;
			case PAGE_SALES -> row.value() + " ชิ้น";
			case PAGE_PLAYTIME -> studio.timeandtime.claimmap.status.PlaytimeStore.formatThai(row.value());
			case PAGE_TRAVEL -> formatWalked(row.value());
			case PAGE_MINING, PAGE_PLACED -> row.value() + " บล็อก";
			case PAGE_MOBS, PAGE_FISH, PAGE_BRED -> row.value() + " ตัว";
			case PAGE_CRAFTED, PAGE_BROKEN -> row.value() + " ชิ้น";
			case PAGE_PVP, PAGE_TRADED -> row.value() + " ครั้ง";
			default -> row.value() + " ครั้ง";
		};
	}

	public static String formatWalked(long centimeters) {
		double blocks = Math.max(0L, centimeters) / 100.0;
		if (blocks >= 1000.0) {
			return String.format(Locale.ROOT, "%.1f กม.", blocks / 1000.0);
		}
		return String.format(Locale.ROOT, "%.1f บล็อก", blocks);
	}

	private static String currency(ClaimMapConfig config) {
		return config != null && config.currencyName != null ? config.currencyName : "Coin";
	}

	private static ItemStack header(int page, int total, int current, int pageCount) {
		ItemStack stack = new ItemStack(Items.NETHER_STAR);
		stack.set(DataComponents.CUSTOM_NAME, Component.literal("§6§lกระดานคะแนน Time SMP"));
		List<Component> lore = new ArrayList<>();
		lore.add(Component.literal("§7หน้า: §f" + pageName(page)));
		lore.add(Component.literal("§7ผู้เล่นทั้งหมด: §f" + total + " คน"));
		lore.add(Component.literal("§7หน้า §f" + current + "§7/§f" + pageCount));
		lore.add(Component.literal("§7เรียงจากมากไปน้อย"));
		lore.add(Component.literal("§8————————————————"));
		lore.add(Component.literal("§8คลิกแท็บด้านบน/ล่างเพื่อสลับหน้า"));
		stack.set(DataComponents.LORE, new ItemLore(lore));
		return stack;
	}

	private static ItemStack entry(Entry row, int rank, int page, String currency) {
		ItemStack stack = new ItemStack(Items.PLAYER_HEAD);
		try {
			// Use the server's local skin file (config/timesmp/skins/<name>.png)
			// so the head shows the same skin as the player does in-game.
			GameProfile profile = SkinRestorerService.applySkin(new GameProfile(row.uuid(), row.name()));
			stack.set(DataComponents.PROFILE, ResolvableProfile.createResolved(profile));
		} catch (RuntimeException ignored) {
			// A broken/legacy name must never stop the leaderboard from opening.
		}
		String medal = switch (rank) {
			case 1 -> "§6#1 ";
			case 2 -> "§7#2 ";
			case 3 -> "§c#3 ";
			default -> "§e#" + rank + " ";
		};
		stack.set(DataComponents.CUSTOM_NAME, Component.literal(medal + "§f" + row.name()));
		List<Component> lore = new ArrayList<>();
		switch (normalizePage(page)) {
			case PAGE_MONEY -> lore.add(Component.literal(
					"§7เงินคงเหลือ: §a" + Money.format(row.value()) + " " + currency));
			case PAGE_TRAVEL -> lore.add(Component.literal(
					"§7การเดินทาง: §b" + formatWalked(row.value())
							+ " §8(เดิน/วิ่ง/ว่าย/เรือ/บิน/ขี่สัตว์)"));
			case PAGE_SALES -> {
				lore.add(Component.literal("§7ขายแล้ว: §d" + row.value() + " ชิ้น"));
				lore.add(Component.literal("§7ได้เงินรวม: §6" + Money.format(row.coins()) + " " + currency));
			}
			case PAGE_PLAYTIME -> lore.add(Component.literal(
					"§7เวลาเล่น: §e" + studio.timeandtime.claimmap.status.PlaytimeStore.formatThai(row.value())));
			case PAGE_MINING -> lore.add(Component.literal("§7ขุด/ทำลาย: §8" + row.value() + " บล็อก"));
			case PAGE_PLACED -> lore.add(Component.literal("§7วางบล็อก: §9" + row.value() + " บล็อก §8(นับจากที่ม็อดเก็บ)"));
			case PAGE_MOBS -> lore.add(Component.literal("§7สังหารมอน: §4" + row.value() + " ตัว"));
			case PAGE_PVP -> lore.add(Component.literal("§7สังหารผู้เล่น: §c" + row.value() + " ครั้ง"));
			case PAGE_FISH -> lore.add(Component.literal("§7ตกปลาได้: §3" + row.value() + " ตัว"));
			case PAGE_CRAFTED -> lore.add(Component.literal("§7คราฟต์: §6" + row.value() + " ชิ้น"));
			case PAGE_BROKEN -> lore.add(Component.literal("§7เครื่องมือพัง: §7" + row.value() + " ชิ้น"));
			case PAGE_BRED -> lore.add(Component.literal("§7เพาะพันธุ์สัตว์: §2" + row.value() + " ตัว"));
			case PAGE_TRADED -> lore.add(Component.literal("§7ค้าขายกับชาวบ้าน: §5" + row.value() + " ครั้ง"));
			default -> lore.add(Component.literal("§7จำนวนการตาย: §c" + row.value() + " ครั้ง"));
		}
		stack.set(DataComponents.LORE, new ItemLore(lore));
		return stack;
	}

	private static List<Component> tabLore(int page) {
		List<Component> lore = new ArrayList<>();
		switch (normalizePage(page)) {
			case PAGE_DEATHS -> {
				lore.add(Component.literal("§7จัดอันดับผู้เล่นตามจำนวนการตาย"));
				lore.add(Component.literal("§7ผู้ที่ตายมากที่สุดจะอยู่บนสุด"));
			}
			case PAGE_MONEY -> lore.add(Component.literal("§7ยอดเงินในกระเป๋าของผู้เล่น"));
			case PAGE_SALES -> {
				lore.add(Component.literal("§7จำนวนชิ้นที่ขายได้ทั้งหมด"));
				lore.add(Component.literal("§7ไม่นับตามจำนวนเงินที่ได้"));
			}
			case PAGE_PLAYTIME -> lore.add(Component.literal("§7เวลาออนไลน์สะสมทั้งหมด"));
			case PAGE_TRAVEL -> {
				lore.add(Component.literal("§7เดิน + วิ่ง + ย่อตัว + ว่ายน้ำ"));
				lore.add(Component.literal("§7เรือ/รถราง/ขี่สัตว์/บิน (อีลีทรา)"));
				lore.add(Component.literal("§8ไม่นับการวาร์ป และไม่นับการตก"));
			}
			case PAGE_MINING -> lore.add(Component.literal("§7นับทุกบล็อกที่ขุด/ทำลาย (วานิลลา)"));
			case PAGE_PLACED -> {
				lore.add(Component.literal("§7นับทุกบล็อกที่วางสำเร็จ"));
				lore.add(Component.literal("§8เก็บโดยม็อดเอง (วานิลลาไม่มีสถิตินี้)"));
			}
			case PAGE_MOBS -> lore.add(Component.literal("§7นับมอนทุกชนิดที่สังหาร (ไม่รวมผู้เล่น)"));
			case PAGE_PVP -> lore.add(Component.literal("§7นับผู้เล่นที่ถูกสังหาร"));
			case PAGE_FISH -> lore.add(Component.literal("§7นับปลา/ของที่ตกได้ด้วยเบ็ด"));
			case PAGE_CRAFTED -> lore.add(Component.literal("§7นับทุกไอเทมที่คราฟต์"));
			case PAGE_BROKEN -> lore.add(Component.literal("§7นับเครื่องมือ/ไอเทมที่พัง"));
			case PAGE_BRED -> lore.add(Component.literal("§7นับสัตว์ที่เพาะพันธุ์"));
			case PAGE_TRADED -> lore.add(Component.literal("§7นับการค้าขายกับชาวบ้าน"));
			default -> {
			}
		}
		return lore;
	}

	private static ItemStack tabButton(String title, boolean selected, List<Component> lore, Item icon) {
		ItemStack stack = new ItemStack(icon);
		stack.set(DataComponents.CUSTOM_NAME, Component.literal(selected ? "§a▶ " + title : title));
		List<Component> lines = new ArrayList<>(lore);
		lines.add(Component.literal(selected ? "§a▶ กำลังแสดงหน้านี้" : "§e[คลิก] เปิดหน้านี้"));
		if (selected) {
			lines.add(Component.literal("§8(หน้านี้กำลังแสดงอยู่)"));
		}
		stack.set(DataComponents.LORE, new ItemLore(lines));
		return stack;
	}

	private static List<Entry> collect(MinecraftServer server, AccountManager accounts,
			EconomyManager economy, SalesTracker sales, int page) {
		Set<UUID> ids = new LinkedHashSet<>();
		if (economy != null) {
			ids.addAll(economy.balancesView().keySet());
		}
		Map<UUID, String> names = new HashMap<>();
		if (accounts != null) {
			for (AccountManager.Identity identity : accounts.identities()) {
				try {
					UUID uuid = UUID.fromString(identity.uuid());
					ids.add(uuid);
					if (identity.name() != null && !identity.name().isBlank()) {
						names.put(uuid, identity.name());
					}
				} catch (RuntimeException ignored) {
					// Skip malformed account rows.
				}
			}
		}
		for (ServerPlayer online : java.util.List.copyOf(server.getPlayerList().getPlayers())) {
			ids.add(online.getUUID());
			names.put(online.getUUID(), online.getScoreboardName());
		}
		// Include players that only have a vanilla stats file (for example an
		// account created before the economy was enabled).
		Path statsDir = server.getWorldPath(LevelResource.PLAYER_STATS_DIR);
		if (Files.isDirectory(statsDir)) {
			try (var stream = Files.list(statsDir)) {
				stream.forEach(file -> {
					String name = file.getFileName().toString();
					if (!name.endsWith(".json")) return;
					try {
						ids.add(UUID.fromString(name.substring(0, name.length() - 5)));
					} catch (RuntimeException ignored) {
						// Not a player stats file.
					}
				});
			} catch (Exception ignored) {
				// Ranking still works with the players we already know.
			}
		}

		Map<String, SalesTracker.PlayerTotal> salesByUuid = new HashMap<>();
		Map<String, SalesTracker.PlayerTotal> salesByName = new HashMap<>();
		if (sales != null) {
			for (SalesTracker.PlayerTotal total : sales.playerTotals()) {
				if (total.uuid() != null && !total.uuid().isBlank()) {
					salesByUuid.put(total.uuid(), total);
					try {
						ids.add(UUID.fromString(total.uuid()));
					} catch (RuntimeException ignored) {
						// Keep the aggregate; it will be matched by name instead.
					}
				}
				if (total.name() != null && !total.name().isBlank()) {
					salesByName.put(total.name().toLowerCase(Locale.ROOT), total);
				}
			}
		}

		StatsReader reader = new StatsReader(server);
		List<Entry> rows = new ArrayList<>(ids.size());
		for (UUID id : ids) {
			String name = names.get(id);
			if (name == null || name.isBlank()) {
				name = id.toString().substring(0, 8);
			}
			long value;
			long coins = 0L;
			switch (normalizePage(page)) {
				case PAGE_PLAYTIME -> {
					var pt = ClaimMap.playtime();
					value = pt == null ? 0L : pt.secondsOf(id);
				}
				case PAGE_MONEY -> value = economy != null ? economy.balance(id) : 0L;
				case PAGE_TRAVEL -> value = travelCm(server, reader, id);
				case PAGE_MINING -> value = metric(server, reader, id, Metric.BLOCK_MINED);
				case PAGE_PLACED -> {
					var placed = ClaimMap.placed();
					value = placed == null ? 0L : placed.placedOf(id);
				}
				case PAGE_MOBS -> value = metric(server, reader, id, Metric.MOB_KILLS);
				case PAGE_PVP -> value = metric(server, reader, id, Metric.PLAYER_KILLS);
				case PAGE_FISH -> value = metric(server, reader, id, Metric.FISH_CAUGHT);
				case PAGE_CRAFTED -> value = metric(server, reader, id, Metric.ITEM_CRAFTED);
				case PAGE_BROKEN -> value = metric(server, reader, id, Metric.ITEM_BROKEN);
				case PAGE_BRED -> value = metric(server, reader, id, Metric.ANIMALS_BRED);
				case PAGE_TRADED -> value = metric(server, reader, id, Metric.TRADED_WITH_VILLAGER);
				case PAGE_SALES -> {
					SalesTracker.PlayerTotal total = salesByUuid.get(id.toString());
					if (total == null) {
						total = salesByName.get(name.toLowerCase(Locale.ROOT));
					}
					value = total != null ? total.items() : 0L;
					coins = total != null ? total.coins() : 0L;
					if (total != null && total.name() != null && !total.name().isBlank()) {
						name = total.name();
					}
				}
				default -> value = metric(server, reader, id, Metric.DEATHS);
			}
			rows.add(new Entry(id, name, value, coins));
		}
		rows.sort((a, b) -> {
			int byValue = Long.compare(b.value(), a.value());
			if (byValue != 0) return byValue;
			if (page == PAGE_SALES) {
				int byCoins = Long.compare(b.coins(), a.coins());
				if (byCoins != 0) return byCoins;
			}
			return a.name().compareToIgnoreCase(b.name());
		});
		return rows;
	}

	private static long metric(MinecraftServer server, StatsReader reader, UUID id, Metric metric) {
		ServerPlayer online = server.getPlayerList().getPlayer(id);
		if (online != null) {
			return onlineMetric(online, metric);
		}
		return reader.metric(id, metric);
	}

	private static long onlineMetric(ServerPlayer player, Metric metric) {
		StatsCounter stats = player.getStats();
		return switch (metric) {
			case DEATHS -> stats.getValue(Stats.CUSTOM.get(Stats.DEATHS));
			case MOB_KILLS -> stats.getValue(Stats.CUSTOM.get(Stats.MOB_KILLS));
			case PLAYER_KILLS -> stats.getValue(Stats.CUSTOM.get(Stats.PLAYER_KILLS));
			case FISH_CAUGHT -> stats.getValue(Stats.CUSTOM.get(Stats.FISH_CAUGHT));
			case ANIMALS_BRED -> stats.getValue(Stats.CUSTOM.get(Stats.ANIMALS_BRED));
			case TRADED_WITH_VILLAGER -> stats.getValue(Stats.CUSTOM.get(Stats.TRADED_WITH_VILLAGER));
			case BLOCK_MINED -> sum(stats, Stats.BLOCK_MINED, BuiltInRegistries.BLOCK);
			case ITEM_CRAFTED -> sum(stats, Stats.ITEM_CRAFTED, BuiltInRegistries.ITEM);
			case ITEM_BROKEN -> sum(stats, Stats.ITEM_BROKEN, BuiltInRegistries.ITEM);
		};
	}

	private static <T> long sum(StatsCounter stats, StatType<T> type, Iterable<T> values) {
		long total = 0L;
		for (T value : values) {
			total += stats.getValue(type, value);
		}
		return total;
	}

	/**
	 * Travel distance (walk, sprint, crouch, swim, boat, minecart, mount, elytra,
	 * …) in centimetres. Warping is never recorded by vanilla, so it is excluded
	 * automatically; falling ({@code FALL_ONE_CM}) is deliberately left out.
	 */
	private static long travelCm(MinecraftServer server, StatsReader reader, UUID uuid) {
		ServerPlayer online = server.getPlayerList().getPlayer(uuid);
		if (online != null) {
			StatsCounter stats = online.getStats();
			long total = 0L;
			for (Identifier key : TRAVEL_STATS) {
				total += stats.getValue(Stats.CUSTOM.get(key));
			}
			return total;
		}
		long total = 0L;
		for (Identifier key : TRAVEL_STATS) {
			total += reader.custom(uuid, key.toString());
		}
		return total;
	}

	/**
	 * Reads (and caches) a player's saved vanilla stats file so a single
	 * {@code /sb} page never re-reads and re-parses the same JSON dozens of
	 * times when totalling many statistics.
	 */
	private static final class StatsReader {
		private final MinecraftServer server;
		private final Map<UUID, JsonObject> cache = new HashMap<>();

		StatsReader(MinecraftServer server) {
			this.server = server;
		}

		private JsonObject stats(UUID uuid) {
			return cache.computeIfAbsent(uuid, key -> {
				Path file = server.getWorldPath(LevelResource.PLAYER_STATS_DIR).resolve(key + ".json");
				if (!Files.isRegularFile(file)) return new JsonObject();
				try {
					JsonObject root = JsonParser.parseString(
							Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
					JsonObject stats = root.getAsJsonObject("stats");
					return stats != null ? stats : new JsonObject();
				} catch (Exception ignored) {
					return new JsonObject();
				}
			});
		}

		long custom(UUID uuid, String key) {
			JsonObject all = stats(uuid);
			if (!all.has("minecraft:custom")) return 0L;
			JsonObject custom = all.getAsJsonObject("minecraft:custom");
			if (custom == null || !custom.has(key)) return 0L;
			try {
				return custom.get(key).getAsLong();
			} catch (RuntimeException ignored) {
				return 0L;
			}
		}

		long categorySum(UUID uuid, String category) {
			JsonObject all = stats(uuid);
			if (!all.has(category)) return 0L;
			JsonObject values = all.getAsJsonObject(category);
			if (values == null) return 0L;
			long total = 0L;
			for (String key : values.keySet()) {
				try {
					total += values.get(key).getAsLong();
				} catch (RuntimeException ignored) {
					// Skip malformed rows.
				}
			}
			return total;
		}

		long metric(UUID uuid, Metric metric) {
			return switch (metric) {
				case DEATHS -> custom(uuid, "minecraft:deaths");
				case MOB_KILLS -> custom(uuid, "minecraft:mob_kills");
				case PLAYER_KILLS -> custom(uuid, "minecraft:player_kills");
				case FISH_CAUGHT -> custom(uuid, "minecraft:fish_caught");
				case ANIMALS_BRED -> custom(uuid, "minecraft:animals_bred");
				case TRADED_WITH_VILLAGER -> custom(uuid, "minecraft:traded_with_villager");
				case BLOCK_MINED -> categorySum(uuid, "minecraft:mined");
				case ITEM_CRAFTED -> categorySum(uuid, "minecraft:crafted");
				case ITEM_BROKEN -> categorySum(uuid, "minecraft:broken");
			};
		}
	}
}
