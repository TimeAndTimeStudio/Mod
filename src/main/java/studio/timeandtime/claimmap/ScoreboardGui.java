package studio.timeandtime.claimmap;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.storage.LevelResource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * {@code /sb} — a two-page leaderboard chest GUI.
 *
 * <p>Page 1 ranks every known player by their vanilla death count (highest
 * first). Page 2 ranks them by their economy balance (richest first). The death
 * count comes from the vanilla statistic {@code minecraft:deaths}: live players
 * are read from their {@code ServerStatsCounter}, offline players from the
 * stats JSON file, so the ranking keeps working for people who are not online.
 */
public final class ScoreboardGui {
	public static final int PAGE_DEATHS = 0;
	public static final int PAGE_MONEY = 1;

	private static final int PAGE_SIZE = 36;
	private static final int FIRST_SLOT = 9;
	private static final int PREV_SLOT = 48;
	private static final int NEXT_SLOT = 50;
	private static final int DEATHS_SLOT = 45;
	private static final int MONEY_SLOT = 49;
	private static final int CLOSE_SLOT = 53;

	private ScoreboardGui() {
	}

	private record Row(UUID uuid, String name, long value) {
	}

	public static void open(ServerPlayer player, AccountManager accounts, EconomyManager economy,
			ClaimMapConfig config, int page, int offset) {
		if (player == null) return;
		MinecraftServer server = ClaimMap.getServer();
		if (server == null) return;

		int activePage = page == PAGE_MONEY ? PAGE_MONEY : PAGE_DEATHS;
		String currency = config != null && config.currencyName != null ? config.currencyName : "Coin";
		List<Row> rows = collect(server, accounts, economy, activePage);

		int pageCount = Math.max(1, (rows.size() + PAGE_SIZE - 1) / PAGE_SIZE);
		int start = Math.max(0, Math.min(offset, (pageCount - 1) * PAGE_SIZE));
		int end = Math.min(rows.size(), start + PAGE_SIZE);

		SimpleContainer container = new SimpleContainer(54);

		container.setItem(4, header(activePage, rows.size(), start / PAGE_SIZE + 1, pageCount));

		for (int i = start; i < end; i++) {
			container.setItem(FIRST_SLOT + (i - start), entry(rows.get(i), i + 1, activePage, currency));
		}

		container.setItem(DEATHS_SLOT, tabButton(
				"§c§lจำนวนการตาย",
				activePage == PAGE_DEATHS,
				List.of(
						Component.literal("§7จัดอันดับผู้เล่นตามสถิติการตายของวานิลลา"),
						Component.literal("§7ผู้ที่ตายมากที่สุดจะอยู่บนสุด"),
						Component.literal(activePage == PAGE_DEATHS ? "§a▶ กำลังแสดงหน้านี้" : "§e[คลิก] เปิดหน้านี้")
				),
				Items.SKELETON_SKULL));

		container.setItem(MONEY_SLOT, tabButton(
				"§a§lเงินคงเหลือ",
				activePage == PAGE_MONEY,
				List.of(
						Component.literal("§7จัดอันดับผู้เล่นตามยอดเงินในกระเป๋า"),
						Component.literal("§7ผู้ที่มีเงินมากที่สุดจะอยู่บนสุด"),
						Component.literal(activePage == PAGE_MONEY ? "§a▶ กำลังแสดงหน้านี้" : "§e[คลิก] เปิดหน้านี้")
				),
				Items.GOLD_INGOT));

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
		container.setItem(CLOSE_SLOT, GuiButtons.button(GuiButtons.BACK,
				Component.literal("§c§lปิด"),
				List.of(Component.literal("§7ปิดกระดานคะแนน"))));

		VirtualChestMenu.open(
				player,
				Component.literal("§8กระดานคะแนน (Scoreboard)"),
				6,
				true,
				container,
				(slotIndex, button, input, sp) -> {
					if (slotIndex == DEATHS_SLOT) {
						sp.closeContainer();
						open(sp, accounts, economy, config, PAGE_DEATHS, 0);
					} else if (slotIndex == MONEY_SLOT) {
						sp.closeContainer();
						open(sp, accounts, economy, config, PAGE_MONEY, 0);
					} else if (slotIndex == PREV_SLOT && start > 0) {
						sp.closeContainer();
						open(sp, accounts, economy, config, activePage, start - PAGE_SIZE);
					} else if (slotIndex == NEXT_SLOT && end < rows.size()) {
						sp.closeContainer();
						open(sp, accounts, economy, config, activePage, start + PAGE_SIZE);
					} else if (slotIndex == CLOSE_SLOT) {
						sp.closeContainer();
					}
				},
				null
		);
	}

	/** Chat fallback used by the console, which cannot open a chest GUI. */
	public static List<Component> textRanking(AccountManager accounts, EconomyManager economy,
			ClaimMapConfig config, int page) {
		List<Component> out = new ArrayList<>();
		MinecraftServer server = ClaimMap.getServer();
		if (server == null) {
			out.add(Component.literal("§cยังไม่มีข้อมูลเซิร์ฟเวอร์"));
			return out;
		}
		int activePage = page == PAGE_MONEY ? PAGE_MONEY : PAGE_DEATHS;
		String currency = config != null && config.currencyName != null ? config.currencyName : "Coin";
		List<Row> rows = collect(server, accounts, economy, activePage);
		out.add(Component.literal("§6=== กระดานคะแนน: "
				+ (activePage == PAGE_MONEY ? "เงินคงเหลือ" : "จำนวนการตาย") + " ==="));
		if (rows.isEmpty()) {
			out.add(Component.literal("§7ยังไม่มีข้อมูลผู้เล่น"));
			return out;
		}
		int limit = Math.min(15, rows.size());
		for (int i = 0; i < limit; i++) {
			Row row = rows.get(i);
			String value = activePage == PAGE_MONEY
					? Money.format(row.value()) + " " + currency
					: row.value() + " ครั้ง";
			out.add(Component.literal("§e#" + (i + 1) + " §f" + row.name() + " §7- §a" + value));
		}
		if (rows.size() > limit) {
			out.add(Component.literal("§7... และอีก " + (rows.size() - limit) + " คน"));
		}
		return out;
	}

	private static ItemStack header(int page, int total, int current, int pageCount) {
		ItemStack stack = new ItemStack(Items.NETHER_STAR);
		stack.set(DataComponents.CUSTOM_NAME, Component.literal("§6§lกระดานคะแนน Time SMP"));
		List<Component> lore = new ArrayList<>();
		lore.add(Component.literal("§7หน้า: " + (page == PAGE_MONEY ? "§aเงินคงเหลือ" : "§cจำนวนการตาย")));
		lore.add(Component.literal("§7ผู้เล่นทั้งหมด: §f" + total + " คน"));
		lore.add(Component.literal("§7หน้า §f" + current + "§7/§f" + pageCount));
		lore.add(Component.literal("§7เรียงจากมากไปน้อย"));
		lore.add(Component.literal("§8————————————————"));
		lore.add(Component.literal("§8คลิกปุ่มด้านล่างเพื่อสลับหน้า"));
		stack.set(DataComponents.LORE, new ItemLore(lore));
		return stack;
	}

	private static ItemStack entry(Row row, int rank, int page, String currency) {
		ItemStack stack = new ItemStack(Items.PLAYER_HEAD);
		try {
			stack.set(DataComponents.PROFILE,
					ResolvableProfile.createResolved(new GameProfile(row.uuid(), row.name())));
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
		if (page == PAGE_MONEY) {
			lore.add(Component.literal("§7เงินคงเหลือ: §a" + Money.format(row.value()) + " " + currency));
		} else {
			lore.add(Component.literal("§7จำนวนการตาย: §c" + row.value() + " ครั้ง"));
		}
		stack.set(DataComponents.LORE, new ItemLore(lore));
		return stack;
	}

	private static ItemStack tabButton(String title, boolean selected, List<Component> lore, net.minecraft.world.item.Item icon) {
		ItemStack stack = new ItemStack(icon);
		stack.set(DataComponents.CUSTOM_NAME, Component.literal(selected ? "§a▶ " + title : title));
		List<Component> lines = new ArrayList<>(lore);
		if (selected) {
			lines.add(Component.literal("§8(หน้านี้กำลังแสดงอยู่)"));
		}
		stack.set(DataComponents.LORE, new ItemLore(lines));
		return stack;
	}

	private static List<Row> collect(MinecraftServer server, AccountManager accounts, EconomyManager economy, int page) {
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
		for (ServerPlayer online : server.getPlayerList().getPlayers()) {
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

		List<Row> rows = new ArrayList<>(ids.size());
		for (UUID id : ids) {
			String name = names.get(id);
			if (name == null || name.isBlank()) {
				name = id.toString().substring(0, 8);
			}
			long value = page == PAGE_MONEY
					? (economy != null ? economy.balance(id) : 0L)
					: deaths(server, id);
			rows.add(new Row(id, name, value));
		}
		rows.sort((a, b) -> {
			int byValue = Long.compare(b.value(), a.value());
			return byValue != 0 ? byValue : a.name().compareToIgnoreCase(b.name());
		});
		return rows;
	}

	private static long deaths(MinecraftServer server, UUID uuid) {
		ServerPlayer online = server.getPlayerList().getPlayer(uuid);
		if (online != null) {
			return online.getStats().getValue(Stats.CUSTOM.get(Stats.DEATHS));
		}
		Path file = server.getWorldPath(LevelResource.PLAYER_STATS_DIR).resolve(uuid + ".json");
		if (!Files.isRegularFile(file)) return 0L;
		try {
			JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
			JsonObject stats = root.getAsJsonObject("stats");
			if (stats == null) return 0L;
			JsonObject custom = stats.getAsJsonObject("minecraft:custom");
			if (custom == null || !custom.has("minecraft:deaths")) return 0L;
			return custom.get("minecraft:deaths").getAsLong();
		} catch (Exception ignored) {
			return 0L;
		}
	}
}
