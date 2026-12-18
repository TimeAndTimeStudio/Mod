package studio.timeandtime.claimmap;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import studio.timeandtime.claimmap.status.BoardFeed;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Records auction lifecycle changes to the dashboard feed
 * ({@link BoardFeed}) so the web "แชท & ประกาศ" page can show the same
 * notification card the auction board produces. Nothing leaves the server:
 * there is no Discord channel and no outbound call.
 *
 * <p>Kept free of any Minecraft type so the manager stays unit-testable off
 * the server. Mirrors {@link OrderBoardFeed}.
 */
public final class AuctionBoardFeed implements AuctionManager.Board {
	private static final int COLOR_NEW = 0x5865F2;
	private static final int COLOR_SOLD = 0x57F287;
	private static final int COLOR_CANCELLED = 0xED4245;
	private static final int COLOR_EXPIRED = 0x99AAB5;

	private static final String FOOTER = "Time SMP • Auction Board";
	/** Thai wall-clock formatting for the card timestamps. */
	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
			.withZone(ZoneId.of("Asia/Bangkok"));

	/** Optional dashboard feed; {@code null} records nothing. */
	private final BoardFeed feed;

	public AuctionBoardFeed(BoardFeed feed) {
		this.feed = feed;
	}

	@Override
	public void onPosted(AuctionManager.Auction a) {
		record(a);
	}

	@Override
	public void onUpdated(AuctionManager.Auction a) {
		record(a);
	}

	private void record(AuctionManager.Auction a) {
		if (feed == null || a == null) return;
		feed.record("auction", a.id, embed(a));
	}

	/**
	 * The embed shown on the card. Shared with the dashboard feed so the web
	 * page renders the notification.
	 */
	public static JsonObject embed(AuctionManager.Auction a) {
		JsonObject embed = new JsonObject();
		embed.addProperty("title", title(a));
		embed.addProperty("color", color(a));

		JsonArray fields = new JsonArray();
		fields.add(field("ผู้ขาย", safe(a.sellerName)));
		fields.add(field("ไอเท็ม", safe(a.label) + " x" + a.count));
		fields.add(field("ราคาเริ่ม", Money.format(Math.max(0L, a.startPrice))));
		fields.add(field("ราคาสูงสุด", a.highBid > 0
				? Money.format(a.highBid) + (a.highBidderName == null ? "" : " • " + a.highBidderName)
				: "ยังไม่มีผู้บิด"));
		boolean closed = AuctionManager.SOLD.equals(a.status) || AuctionManager.CANCELLED.equals(a.status)
				|| AuctionManager.EXPIRED.equals(a.status);
		long shownAt = closed && a.closedAt != null ? a.closedAt : a.endsAt;
		fields.add(field(closed ? "ปิดเมื่อ" : "หมดเวลา", TIME.format(Instant.ofEpochMilli(shownAt))));
		fields.add(field("รหัส", a.id));
		embed.add("fields", fields);

		JsonObject footer = new JsonObject();
		footer.addProperty("text", FOOTER);
		embed.add("footer", footer);
		return embed;
	}

	private static String title(AuctionManager.Auction a) {
		String suffix = " • " + a.id;
		if (AuctionManager.SOLD.equals(a.status)) {
			return "🏆 ประมูลปิด (ขายแล้ว)" + suffix;
		}
		if (AuctionManager.CANCELLED.equals(a.status)) return "❌ ยกเลิกการประมูล" + suffix;
		if (AuctionManager.EXPIRED.equals(a.status)) return "⌛ ประมูลจบ (ไม่มีผู้บิด)" + suffix;
		return "🔨 ประมูลใหม่" + suffix;
	}

	private static int color(AuctionManager.Auction a) {
		if (AuctionManager.SOLD.equals(a.status)) return COLOR_SOLD;
		if (AuctionManager.CANCELLED.equals(a.status)) return COLOR_CANCELLED;
		if (AuctionManager.EXPIRED.equals(a.status)) return COLOR_EXPIRED;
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
