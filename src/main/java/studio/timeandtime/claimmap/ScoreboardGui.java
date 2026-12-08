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
 * {@code /sb} — a four-page leaderboard chest GUI.
 *
 * <p>The pages rank every known player by vanilla death count, economy balance,
 * walked distance (walk + sprint + crouch) or total items sold. Deaths and
 * distance come from the vanilla statistics, so offline players are included;
 * sales come from {@link SalesTracker#playerTotals()}.
 */
public final class ScoreboardGui {
	public static final int PAGE_DEATHS = 0;
	public static final int PAGE_MONEY = 1;
	public static final int PAGE_WALKED = 2;
	public static final int PAGE_SALES = 3;
	public static final int PAGE_PLAYTIME = 4;

	private static final int PAGE_SIZE = 36;
	private static final int FIRST_SLOT = 9;
	private static final int PREV_SLOT = 50;
	private static final int NEXT_SLOT = 52;
	private static final int DEATHS_SLOT = 45;
	private static final int MONEY_SLOT = 46;
	private static final int WALKED_SLOT = 47;
	private static final int SALES_SLOT = 48;
	private static final int PLAYTIME_SLOT = 49;

	private ScoreboardGui() {
	}

	public record Entry(UUID uuid, String name, long value, long coins) {
	}

	public static int normalizePage(int page) {
		return page >= PAGE_DEATHS && page <= PAGE_PLAYTIME ? page : PAGE_DEATHS;
	}

	public static String pageName(int page) {
		return switch (normalizePage(page)) {
			case PAGE_MONEY -> "เงินคงเหลือ";
			case PAGE_WALKED -> "ระยะเดิน";
			case PAGE_SALES -> "จำนวนการขาย (ชิ้น)";
			case PAGE_PLAYTIME -> "เวลาเล่น (ชั่วโมง)";
			default -> "จำนวนการตาย";
		};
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

		container.setItem(DEATHS_SLOT, tabButton(
				"§c§lจำนวนการตาย", activePage == PAGE_DEATHS,
				List.of(
						Component.literal("§7จัดอันดับผู้เล่นตามสถิติการตายของวานิลลา"),
						Component.literal("§7ผู้ที่ตายมากที่สุดจะอยู่บนสุด"),
						Component.literal(activePage == PAGE_DEATHS ? "§a▶ กำลังแสดงหน้านี้" : "§e[คลิก] เปิดหน้านี้")
				),
				Items.SKELETON_SKULL));

		container.setItem(MONEY_SLOT, tabButton(
				"§a§lเงินคงเหลือ", activePage == PAGE_MONEY,
				List.of(
						Component.literal("§7จัดอันดับผู้เล่นตามยอดเงินในกระเป๋า"),
						Component.literal("§7ผู้ที่มีเงินมากที่สุดจะอยู่บนสุด"),
						Component.literal(activePage == PAGE_MONEY ? "§a▶ กำลังแสดงหน้านี้" : "§e[คลิก] เปิดหน้านี้")
				),
				Items.GOLD_INGOT));

		container.setItem(WALKED_SLOT, tabButton(
				"§b§lระยะเดิน", activePage == PAGE_WALKED,
				List.of(
						Component.literal("§7นับระยะเดิน + วิ่ง + ย่อตัว (บล็อก/กม.)"),
						Component.literal("§7ไม่นับว่ายน้ำ/บิน/ขี่สัตว์"),
						Component.literal(activePage == PAGE_WALKED ? "§a▶ กำลังแสดงหน้านี้" : "§e[คลิก] เปิดหน้านี้")
				),
				Items.IRON_BOOTS));

		container.setItem(SALES_SLOT, tabButton(
				"§d§lจำนวนการขาย (ชิ้น)", activePage == PAGE_SALES,
				List.of(
						Component.literal("§7นับจำนวนชิ้นที่ขายได้ทั้งหมด"),
						Component.literal("§7ไม่นับตามจำนวนเงินที่ได้"),
						Component.literal(activePage == PAGE_SALES ? "§a▶ กำลังแสดงหน้านี้" : "§e[คลิก] เปิดหน้านี้")
				),
				Items.EMERALD));

		container.setItem(PLAYTIME_SLOT, tabButton(
				"§e§lเวลาเล่น (ชั่วโมง)", activePage == PAGE_PLAYTIME,
				List.of(
						Component.literal("§7จัดอันดับผู้เล่นตามเวลาออนไลน์สะสม"),
						Component.literal("§7ผู้ที่เล่นนานที่สุดจะอยู่บนสุด"),
						Component.literal(activePage == PAGE_PLAYTIME ? "§a▶ กำลังแสดงหน้านี้" : "§e[คลิก] เปิดหน้านี้")
				),
				Items.CLOCK));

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
					if (slotIndex == DEATHS_SLOT) {
						open(sp, accounts, economy, config, sales, PAGE_DEATHS, 0);
					} else if (slotIndex == MONEY_SLOT) {
						open(sp, accounts, economy, config, sales, PAGE_MONEY, 0);
					} else if (slotIndex == WALKED_SLOT) {
						open(sp, accounts, economy, config, sales, PAGE_WALKED, 0);
					} else if (slotIndex == SALES_SLOT) {
						open(sp, accounts, economy, config, sales, PAGE_SALES, 0);
					} else if (slotIndex == PLAYTIME_SLOT) {
						open(sp, accounts, economy, config, sales, PAGE_PLAYTIME, 0);
					} else if (slotIndex == PREV_SLOT && start > 0) {
						open(sp, accounts, economy, config, sales, activePage, start - PAGE_SIZE);
					} else if (slotIndex == NEXT_SLOT && end < rows.size()) {
						open(sp, accounts, economy, config, sales, activePage, start + PAGE_SIZE);
					}
				},
				null
		);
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
	 * Shared ranking used by the in-game pages and the Discord {@code /sb}
	 * command. {@code limit <= 0} returns every player.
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
			case PAGE_WALKED -> formatWalked(row.value());
			case PAGE_SALES -> row.value() + " ชิ้น";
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
		lore.add(Component.literal("§8คลิกแท็บด้านล่างเพื่อสลับหน้า"));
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
		switch (page) {
			case PAGE_MONEY -> lore.add(Component.literal(
					"§7เงินคงเหลือ: §a" + Money.format(row.value()) + " " + currency));
			case PAGE_WALKED -> lore.add(Component.literal(
					"§7ระยะเดิน: §b" + formatWalked(row.value())));
			case PAGE_SALES -> {
				lore.add(Component.literal("§7ขายแล้ว: §d" + row.value() + " ชิ้น"));
				lore.add(Component.literal("§7ได้เงินรวม: §6" + Money.format(row.coins()) + " " + currency));
			}
			case PAGE_PLAYTIME -> lore.add(Component.literal(
					"§7เวลาเล่น: §e" + studio.timeandtime.claimmap.status.PlaytimeStore.formatThai(row.value())));
			default -> lore.add(Component.literal("§7จำนวนการตาย: §c" + row.value() + " ครั้ง"));
		}
		stack.set(DataComponents.LORE, new ItemLore(lore));
		return stack;
	}

	private static ItemStack tabButton(String title, boolean selected, List<Component> lore,
			net.minecraft.world.item.Item icon) {
		ItemStack stack = new ItemStack(icon);
		stack.set(DataComponents.CUSTOM_NAME, Component.literal(selected ? "§a▶ " + title : title));
		List<Component> lines = new ArrayList<>(lore);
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

		List<Entry> rows = new ArrayList<>(ids.size());
		for (UUID id : ids) {
			String name = names.get(id);
			if (name == null || name.isBlank()) {
				name = id.toString().substring(0, 8);
			}
			long value;
			long coins = 0L;
			switch (page) {
				case PAGE_PLAYTIME -> {
					var pt = ClaimMap.playtime();
					value = pt == null ? 0L : pt.secondsOf(id);
				}
				case PAGE_MONEY -> value = economy != null ? economy.balance(id) : 0L;
				case PAGE_WALKED -> value = walkCm(server, id);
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
				default -> value = deaths(server, id);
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

	private static long deaths(MinecraftServer server, UUID uuid) {
		ServerPlayer online = server.getPlayerList().getPlayer(uuid);
		if (online != null) {
			return online.getStats().getValue(Stats.CUSTOM.get(Stats.DEATHS));
		}
		return offlineCustom(server, uuid, "minecraft:deaths");
	}

	/** Walk + sprint + crouch, in centimetres (matches the vanilla stats). */
	private static long walkCm(MinecraftServer server, UUID uuid) {
		ServerPlayer online = server.getPlayerList().getPlayer(uuid);
		if (online != null) {
			return online.getStats().getValue(Stats.CUSTOM.get(Stats.WALK_ONE_CM))
					+ online.getStats().getValue(Stats.CUSTOM.get(Stats.SPRINT_ONE_CM))
					+ online.getStats().getValue(Stats.CUSTOM.get(Stats.CROUCH_ONE_CM));
		}
		return offlineCustom(server, uuid, "minecraft:walk_one_cm")
				+ offlineCustom(server, uuid, "minecraft:sprint_one_cm")
				+ offlineCustom(server, uuid, "minecraft:crouch_one_cm");
	}

	private static long offlineCustom(MinecraftServer server, UUID uuid, String key) {
		Path file = server.getWorldPath(LevelResource.PLAYER_STATS_DIR).resolve(uuid + ".json");
		if (!Files.isRegularFile(file)) return 0L;
		try {
			JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
			JsonObject stats = root.getAsJsonObject("stats");
			if (stats == null) return 0L;
			JsonObject custom = stats.getAsJsonObject("minecraft:custom");
			if (custom == null || !custom.has(key)) return 0L;
			return custom.get(key).getAsLong();
		} catch (Exception ignored) {
			return 0L;
		}
	}
}
