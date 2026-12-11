package studio.timeandtime.claimmap;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Renders the order board as colored Discord embed cards in a dedicated channel
 * ({@link ClaimMapConfig#discordOrderChannelId}). A new order posts a blue
 * "new" card; filling, cancelling or expiry edits that same message into the
 * matching color. The poster is still told in-game by the existing
 * {@link MarketNotifier}; nothing is announced in the main Discord channel.
 *
 * <p>Every Discord call is asynchronous (see {@link DiscordRest}); the message
 * id returned by the first post is persisted on the order so later edits — and
 * a server restart — keep editing the same card. Mentions are always disabled.
 */
public final class OrderBoardDiscord implements OrderManager.Board {
	private static final int COLOR_NEW = 0x5865F2;
	private static final int COLOR_FILLED = 0x57F287;
	private static final int COLOR_CANCELLED = 0xED4245;
	private static final int COLOR_EXPIRED = 0x99AAB5;

	private static final String FOOTER = "Time SMP • Order Board";
	/** Thai wall-clock formatting for the card timestamps. */
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
			.withZone(ZoneId.of("Asia/Bangkok"));

	private final ClaimMapConfig config;
	private final OrderManager orders;
	private final DiscordRest rest;

	public OrderBoardDiscord(ClaimMapConfig config, OrderManager orders) {
		this.config = config;
		this.orders = orders;
		this.rest = new DiscordRest(config.discordBotToken);
	}

	@Override
	public void onPosted(OrderManager.Order o) {
		String channel = channelId();
		if (channel == null || o == null) return;
		rest.postMessage(channel, card(o)).thenAccept(response -> {
			if (response != null && response.has("id")) {
				orders.setDiscordMessageId(o.id, response.get("id").getAsString());
			} else {
				ClaimMap.LOGGER.warn("[timesmp] Order board post failed for {}", o.id);
			}
		});
	}

	@Override
	public void onUpdated(OrderManager.Order o) {
		String channel = channelId();
		if (channel == null || o == null) return;
		String messageId = o.discordMessageId;
		if (messageId == null || messageId.isBlank()) {
			// Nothing posted yet (board wired late, or the first post failed).
			onPosted(o);
			return;
		}
		rest.editMessage(channel, messageId, card(o)).thenAccept(response -> {
			if (response == null) {
				// Message deleted, wrong id or missing permission: post a fresh card.
				ClaimMap.LOGGER.warn("[timesmp] Order board edit failed for {}; posting a fresh card", o.id);
				onPosted(o);
			}
		});
	}

	/** Channel to post in, or {@code null} when the board is disabled. */
	private String channelId() {
		if (!config.discordEnabled || !rest.configured()) return null;
		String channel = config.discordOrderChannelId;
		if (channel == null || channel.isBlank()) return null;
		return channel;
	}

	/** Builds the full message payload for one order card. */
	private JsonObject card(OrderManager.Order o) {
		JsonObject embed = new JsonObject();
		embed.addProperty("title", title(o));
		embed.addProperty("color", color(o));

		JsonArray fields = new JsonArray();
		fields.add(field("ผู้ลง", safe(o.buyerName)));
		fields.add(field("ไอเท็ม", safe(o.label) + " x" + o.count));
		fields.add(field("ราคา/ชิ้น", Money.format(o.price)));
		fields.add(field("รวม (escrow)", Money.format(o.total())));
		fields.add(field("หมดอายุ", TIME.format(Instant.ofEpochMilli(o.expiresAt))));
		if (OrderManager.FILLED.equals(o.status)) {
			fields.add(field("เต็มโดย", safe(o.fillerName)));
			if (o.filledAt != null) {
				fields.add(field("เวลาที่เติม", TIME.format(Instant.ofEpochMilli(o.filledAt))));
			}
		}
		embed.add("fields", fields);

		JsonObject footer = new JsonObject();
		footer.addProperty("text", FOOTER);
		embed.add("footer", footer);

		JsonArray embeds = new JsonArray();
		embeds.add(embed);
		JsonObject payload = new JsonObject();
		payload.add("embeds", embeds);
		JsonObject mentions = new JsonObject();
		mentions.add("parse", new JsonArray());
		payload.add("allowed_mentions", mentions);
		return payload;
	}

	private static String title(OrderManager.Order o) {
		String suffix = " • " + o.id;
		if (OrderManager.FILLED.equals(o.status)) return "✅ ออเดอร์เต็มแล้ว" + suffix;
		if (OrderManager.CANCELLED.equals(o.status)) return "❌ ยกเลิก" + suffix;
		if (OrderManager.EXPIRED.equals(o.status)) return "⌛ หมดอายุ" + suffix;
		return "🛒 ออเดอร์ใหม่" + suffix;
	}

	private static int color(OrderManager.Order o) {
		if (OrderManager.FILLED.equals(o.status)) return COLOR_FILLED;
		if (OrderManager.CANCELLED.equals(o.status)) return COLOR_CANCELLED;
		if (OrderManager.EXPIRED.equals(o.status)) return COLOR_EXPIRED;
		return COLOR_NEW;
	}

	private static JsonObject field(String name, String value) {
		JsonObject f = new JsonObject();
		f.addProperty("name", name);
		f.addProperty("value", value == null || value.isBlank() ? "-" : value);
		f.addProperty("inline", true);
		return f;
	}

	private static String safe(String s) {
		return s == null || s.isBlank() ? "ผู้เล่น" : s;
	}
}
