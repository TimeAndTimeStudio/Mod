package studio.timeandtime.claimmap;

import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundTabListPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Keeps the player list (Tab) grouped by the world each player is currently in.
 *
 * <p>The display name becomes {@code §e[lobby] §fName}, {@code §a[main] §fName}
 * or {@code §b[world] §fName}; the list order puts every player of the same
 * world next to each other (lobby first, then main, then the rest). Vanilla only
 * refreshes a player's list entry on join, so the entry is re-broadcast whenever
 * the label changes (for example after a /wo warp) and periodically to undo any
 * vanilla refresh that would otherwise drop the world prefix.
 *
 * <p>26.3's {@code ServerPlayer#getTabListDisplayName}/{@code getTabListOrder}
 * are constant stubs with no backing fields, so {@link mixin.ServerPlayerTabListMixin}
 * feeds the values computed here into every {@code ClientboundPlayerInfoUpdatePacket.Entry}.
 */
public final class TabListManager {
	private static final int REFRESH_TICKS = 200;
	private static final DateTimeFormatter REAL_CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");
	private static final ZoneId BANGKOK = ZoneId.of("Asia/Bangkok");

	private record Sent(String key, int tick) {
	}

	private final Map<UUID, Sent> lastSent = new HashMap<>();

	public void tick(MinecraftServer server) {
		if (server == null) return;
		int now = server.getTickCount();
		if (now % 20 != 0) return;
		List<ServerPlayer> players = server.getPlayerList().getPlayers();
		if (players.isEmpty()) {
			lastSent.clear();
			return;
		}
		for (ServerPlayer player : players) {
			String world = worldName(player);
			String key = world + '\u0000' + order(world);
			Sent prev = lastSent.get(player.getUUID());
			if (prev != null && prev.key().equals(key) && now - prev.tick() < REFRESH_TICKS) continue;
			lastSent.put(player.getUUID(), new Sent(key, now));
			refresh(server, player);
		}
		// Forget players that logged out so a re-join starts clean.
		lastSent.keySet().removeIf(uuid -> server.getPlayerList().getPlayer(uuid) == null);
		updateDaylightCycle(server);
		broadcastWorldTimes(server);
	}

	private static final Map<net.minecraft.core.Holder<net.minecraft.world.clock.WorldClock>, Boolean> lastClockPaused = new java.util.HashMap<>();

	/** Pauses each world's clock independently when no players are in it (lobby keeps real-world clock). */
	private static void updateDaylightCycle(MinecraftServer server) {
		var clockManager = server.clockManager();
		Map<net.minecraft.core.Holder<net.minecraft.world.clock.WorldClock>, Boolean> clockHasPlayers = new java.util.HashMap<>();
		for (ServerLevel lvl : server.getAllLevels()) {
			if (studio.timeandtime.claimmap.world.WorldManager.isLobby(lvl)) continue;
			var optClock = lvl.dimensionType().defaultClock();
			if (optClock.isEmpty()) continue;
			var clock = optClock.get();
			boolean hasPlayers = !lvl.players().isEmpty();
			clockHasPlayers.merge(clock, hasPlayers, (a, b) -> a || b);
		}
		for (var entry : clockHasPlayers.entrySet()) {
			var clock = entry.getKey();
			boolean shouldPause = !entry.getValue();
			Boolean prev = lastClockPaused.get(clock);
			if (prev == null || prev != shouldPause) {
				try {
					clockManager.setPaused(clock, shouldPause);
					lastClockPaused.put(clock, shouldPause);
				} catch (Throwable ignored) {
				}
			}
		}
	}

	private static final Map<UUID, String> lastTabPerPlayer = new HashMap<>();

	/** Sends a per-player Tab list header/footer with world times, clear timer, and player balance. */
	private static void broadcastWorldTimes(MinecraftServer server) {
		var players = server.getPlayerList().getPlayers();
		if (players.isEmpty()) {
			lastTabPerPlayer.clear();
			return;
		}
		lastTabPerPlayer.keySet().removeIf(uuid -> server.getPlayerList().getPlayer(uuid) == null);

		StringBuilder baseFooter = new StringBuilder();
		String realTime = ZonedDateTime.now(BANGKOK).format(REAL_CLOCK);
		baseFooter.append("§eLobby: §f").append(realTime);

		ServerLevel overworld = server.overworld();
		if (overworld != null) {
			baseFooter.append("\n§aMain: §f").append(formatMcTime(overworld.getDefaultClockTime()));
		}
		for (ServerLevel lvl : server.getAllLevels()) {
			if (lvl == overworld) continue;
			if (lvl.players().isEmpty()) continue;
			String label = studio.timeandtime.claimmap.world.WorldLabels.label(lvl);
			if ("lobby".equals(label) || "nether".equals(label) || "end".equals(label)
					|| label.contains("nether") || label.contains("end")) {
				continue;
			}
			baseFooter.append("\n§b").append(label).append(": §f").append(formatMcTime(lvl.getDefaultClockTime()));
		}

		long clearSec = GroundItemCleaner.secondsLeft();
		if (clearSec > 0) {
			long mins = clearSec / 60;
			long secs = clearSec % 60;
			baseFooter.append("\n\n§7ล้างไอเท็มในอีก §6").append(mins).append(" นาที ").append(secs).append(" วิ");
		}

		String headerStr = "§6§lTime SMP §7(" + players.size() + " ออนไลน์)";
		String baseStr = baseFooter.toString();
		ClaimMap cm = ClaimMap.instance();
		EconomyManager econ = cm == null ? null : cm.economy();
		String currency = (cm != null && cm.config() != null && cm.config().currencyName != null)
				? cm.config().currencyName : "Eria";

		for (ServerPlayer sp : players) {
			String footerStr = baseStr;
			if (econ != null) {
				long bal = econ.balance(sp.getUUID());
				footerStr = baseStr + "\n§eเงินของคุณ: §6" + Money.format(bal) + " " + currency;
			}
			String key = headerStr + "\n" + footerStr;
			if (key.equals(lastTabPerPlayer.get(sp.getUUID()))) continue;
			lastTabPerPlayer.put(sp.getUUID(), key);
			sp.connection.send(new ClientboundTabListPacket(Component.literal(headerStr), Component.literal(footerStr)));
		}
	}

	private static String formatMcTime(long dayTime) {
		long t = Math.floorMod(dayTime + 6000L, 24000L);
		int hours = (int) (t / 1000L);
		int mins = (int) ((t % 1000L) * 60L / 1000L);
		String icon = (hours >= 6 && hours < 18) ? "§e☀ " : "§9🌙 ";
		return String.format("%s§f%02d:%02d", icon, hours, mins);
	}

	/** Reset one player so the next tick sends the entry again (on join/respawn). */
	public void invalidate(UUID uuid) {
		if (uuid != null) lastSent.remove(uuid);
	}

	private static void refresh(MinecraftServer server, ServerPlayer player) {
		ClientboundPlayerInfoUpdatePacket packet = new ClientboundPlayerInfoUpdatePacket(
				EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME,
						ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LIST_ORDER),
				List.of(player));
		server.getPlayerList().broadcastAll(packet);
	}

	/** Tab list name for one player; used by the ServerPlayer mixin. */
	public static Component displayNameFor(ServerPlayer player) {
		if (player == null || player.level() == null) return null;
		String world = worldName(player);
		String color = switch (world) {
			case "lobby" -> "§e";
			case "main" -> "§a";
			default -> "§b";
		};
		return Component.literal(color + "[" + world + "] §f" + player.getScoreboardName());
	}

	/** Tab list sort order for one player; used by the ServerPlayer mixin. */
	public static int orderFor(ServerPlayer player) {
		if (player == null || player.level() == null) return 0;
		return order(worldName(player));
	}

	private static int order(String world) {
		if ("lobby".equals(world)) return 0;
		if ("main".equals(world)) return 1;
		return 2 + Math.floorMod(world.hashCode(), 100_000);
	}

	private static String worldName(ServerPlayer player) {
		if (player == null || player.level() == null) return "unknown";
		return studio.timeandtime.claimmap.world.WorldLabels.label(player.level());
	}
}
