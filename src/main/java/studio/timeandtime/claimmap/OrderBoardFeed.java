package studio.timeandtime.claimmap;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import studio.timeandtime.claimmap.status.BoardFeed;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Records order lifecycle changes to the dashboard feed
 * ({@link BoardFeed}) so the web "แชท & ประกาศ" page can show the same
 * notification card the order board produces. Nothing leaves the server:
 * there is no Discord channel and no outbound call.
 *
 * <p>Kept free of any Minecraft type so the manager stays unit-testable off
 * the server. Mirrors {@link AuctionBoardFeed}.
 */
public final class OrderBoardFeed implements OrderManager.Board {
	private static final int COLOR_NEW = 0x5865F2;
	private static final int COLOR_FILLED = 0x57F287;
	private static final int COLOR_CANCELLED = 0xED4245;

	private static final String FOOTER = "Time SMP • Order Board";
	/** Thai wall-clock formatting for the card timestamps. */
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
			.withZone(ZoneId.of("Asia/Bangkok"));

	/** Optional dashboard feed; {@code null} records nothing. */
	private final BoardFeed feed;

	public OrderBoardFeed(BoardFeed feed) {
		this.feed = feed;
	}

	@Override
	public void onPosted(OrderManager.Order o) {
		record(o);
	}

	@Override
	public void onUpdated(OrderManager.Order o) {
		record(o);
	}

	private void record(OrderManager.Order o) {
		if (feed == null || o == null) return;
		feed.record("order", o.id, embed(o));
	}

	/**
	 * The embed shown on the card. Shared with the dashboard feed so the web
	 * page renders the notification.
	 */
	public static JsonObject embed(OrderManager.Order o) {
		JsonObject embed = new JsonObject();
		embed.addProperty("title", title(o));
		embed.addProperty("color", color(o));

		JsonArray fields = new JsonArray();
		fields.add(field("ผู้ลง", safe(o.buyerName)));
		fields.add(field("ไอเท็ม", safe(o.label) + " x" + o.count));
		fields.add(field("ราคา/ชิ้น", Money.format(o.price)));
		boolean filled = OrderManager.FILLED.equals(o.status);
		fields.add(field(filled ? "จ่ายรวม" : "คงเหลือ (escrow)",
				Money.format(filled ? o.total() : o.remainingEscrow())));
		if (o.delivered > 0) {
			fields.add(field("ส่งแล้ว", o.delivered + "/" + o.count));
		}
		if (filled) {
			fields.add(field("เต็มโดย", safe(o.fillerName)));
			if (o.filledAt != null) {
				fields.add(field("เวลาที่เติม", TIME.format(Instant.ofEpochMilli(o.filledAt))));
			}
		}
		embed.add("fields", fields);

		JsonObject footer = new JsonObject();
		footer.addProperty("text", FOOTER);
		embed.add("footer", footer);
		return embed;
	}

	private static String title(OrderManager.Order o) {
		String suffix = " • " + o.id;
		if (OrderManager.FILLED.equals(o.status)) return "✅ ออเดอร์เต็มแล้ว" + suffix;
		if (OrderManager.CANCELLED.equals(o.status) || OrderManager.EXPIRED.equals(o.status)) {
			return "❌ ปิด/ยกเลิก" + suffix;
		}
		if (o.delivered > 0) return "🛒 ออเดอร์ใหม่ (ส่งแล้ว " + o.delivered + "/" + o.count + ")" + suffix;
		return "🛒 ออเดอร์ใหม่" + suffix;
	}

	private static int color(OrderManager.Order o) {
		if (OrderManager.FILLED.equals(o.status)) return COLOR_FILLED;
		if (OrderManager.CANCELLED.equals(o.status) || OrderManager.EXPIRED.equals(o.status)) {
			return COLOR_CANCELLED;
		}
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
