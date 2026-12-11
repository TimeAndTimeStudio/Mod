package studio.timeandtime.claimmap;

import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Sends stored {@link MarketNoticeStore} notices to players on the server
 * thread: immediately when the recipient is online, and as one summary message
 * the next time an offline player logs in.
 */
public final class MarketNoticeDelivery {
	private static final int MAX_LINES = 8;

	private final MarketNoticeStore store;
	private final ClaimMapConfig cfg;

	public MarketNoticeDelivery(MarketNoticeStore store, ClaimMapConfig cfg) {
		this.store = store;
		this.cfg = cfg;
	}

	public void register() {
		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			try {
				deliverTo(handler.getPlayer());
			} catch (RuntimeException e) {
				ClaimMap.LOGGER.warn("[timesmp] Could not deliver market notices on join: {}", e.getMessage());
			}
		});
	}

	/** Called from the auction ticker once per second. */
	public void deliverPending(MinecraftServer server) {
		if (server == null) return;
		for (String uuid : store.undeliveredRecipients()) {
			ServerPlayer player;
			try {
				player = server.getPlayerList().getPlayer(UUID.fromString(uuid));
			} catch (RuntimeException e) {
				continue;
			}
			if (player != null) deliverTo(player);
		}
	}

	/** Sends every undelivered notice for this player as one chat summary. */
	public void deliverTo(ServerPlayer player) {
		if (player == null) return;
		List<MarketNoticeStore.Notice> pending = store.pending(player.getUUID().toString());
		if (pending.isEmpty()) return;

		List<String> ids = new ArrayList<>(pending.size());
		for (MarketNoticeStore.Notice n : pending) ids.add(n.id);

		player.sendSystemMessage(Component.literal("§6[ตลาด] §fคุณมีการแจ้งเตือนใหม่ §e" + pending.size() + " §fรายการ"));
		int shown = 0;
		for (MarketNoticeStore.Notice n : pending) {
			if (shown >= MAX_LINES) {
				player.sendSystemMessage(Component.literal("§7...และอีก " + (pending.size() - MAX_LINES) + " รายการ"));
				break;
			}
			player.sendSystemMessage(Component.literal(line(n)));
			shown++;
		}
		store.markDelivered(ids);
	}

	private String line(MarketNoticeStore.Notice n) {
		String cur = cfg.currencyName;
		String item = n.label == null || n.label.isBlank() ? shortId(n.itemId) : n.label;
		String who = n.fromName == null || n.fromName.isBlank() ? "ผู้เล่น" : n.fromName;
		String money = Money.format(n.amount) + " " + cur;
		String amountText = n.count > 1 ? item + " §7x" + n.count : item;
		return switch (n.type == null ? "" : n.type) {
			case "market_sale" -> "§a• §f" + who + " ซื้อ " + amountText + " ของคุณ §7→ §a+" + money;
			case "auction_bid" -> "§e• §f" + who + " ประมูล " + amountText + " §7ที่ §6" + money;
			case "auction_outbid" -> "§9• §fคุณถูกแซงราคา " + amountText + " §7(ตอนนี้ §6" + money + "§7)";
			case "auction_sold" -> "§a• §fขาย " + amountText + " ได้ §a" + money + " §7(ผู้ซื้อ " + who + ")";
			case "auction_won" -> "§6• §fคุณชนะประมูล " + amountText + " §7ที่ §6" + money;
			case "order_filled" -> "§a• §f" + who + " ส่ง " + amountText
					+ " ตามออเดอร์ของคุณแล้ว §7(อยู่ในกล่องรับของ, จ่ายไป §6" + money + "§7)";
			case "server_bid" -> "§e• §f" + who + " ประมูล " + amountText + " §7ที่ §6" + money;
			case "server_sale" -> "§a• §f" + who + " ซื้อ " + amountText + " §7→ §a+" + money;
			default -> "§7• §f" + amountText + " §7" + money;
		};
	}

	private static String shortId(String id) {
		if (id == null) return "ไอเท็ม";
		int i = id.indexOf(':');
		return i >= 0 ? id.substring(i + 1) : id;
	}
}