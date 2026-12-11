package studio.timeandtime.claimmap;

import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Turns market/auction events into {@link MarketNoticeStore} rows.
 *
 * <p>Managers call this <em>after</em> the money move committed, so a failed
 * purchase or bid never creates a notice. Delivery to chat happens later on the
 * server thread ({@link MarketNoticeDelivery}); this class only persists.
 */
public final class MarketNotifier {
	private final MarketNoticeStore store;
	private final ClaimMapConfig cfg;
	private final LongSupplier now;
	private final Map<String, Long> lastByKey = new HashMap<>();

	public MarketNotifier(MarketNoticeStore store, ClaimMapConfig cfg, LongSupplier now) {
		this.store = store;
		this.cfg = cfg;
		this.now = now;
	}

	/** A player's fixed-price listing was bought. */
	public void marketSale(String sellerUuid, String itemId, String label, int count,
	                       long amount, String buyerName, String ref) {
		if (!cfg.chatNotifyMarket || sellerUuid == null) return;
		if (throttled("market_sale:" + sellerUuid + ":" + ref, now.getAsLong())) return;
		store.add(sellerUuid, "market_sale", itemId, label, count, amount, buyerName, ref);
	}

	/** Someone bid on an auction; the seller (or the web feed) is told. */
	public void auctionBid(String sellerUuid, boolean serverOwned, String itemId, String label, int count,
	                       long amount, String bidderName, String ref) {
		if (serverOwned) {
			serverActivity("server_bid", itemId, label, count, amount, bidderName, ref);
			return;
		}
		if (!cfg.chatNotifyMarket || sellerUuid == null) return;
		if (throttled("auction_bid:" + sellerUuid + ":" + ref, now.getAsLong())) return;
		store.add(sellerUuid, "auction_bid", itemId, label, count, amount, bidderName, ref);
	}

	/** The previous high bidder was outbid. */
	public void auctionOutbid(String prevBidderUuid, String itemId, String label, int count,
	                          long amount, String ref) {
		if (!cfg.chatNotifyOutbid || prevBidderUuid == null) return;
		store.add(prevBidderUuid, "auction_outbid", itemId, label, count, amount, null, ref);
	}

	/** An auction ended with a sale or was bought out; the seller is told. */
	public void auctionSold(String sellerUuid, boolean serverOwned, String itemId, String label, int count,
	                        long amount, String buyerName, String ref) {
		if (serverOwned) {
			serverActivity("server_sale", itemId, label, count, amount, buyerName, ref);
			return;
		}
		if (!cfg.chatNotifyMarket || sellerUuid == null) return;
		store.add(sellerUuid, "auction_sold", itemId, label, count, amount, buyerName, ref);
	}

	/** The winning bidder is told what they won. */
	public void auctionWon(String winnerUuid, String itemId, String label, int count,
	                       long amount, String ref) {
		if (!cfg.chatNotifyMarket || winnerUuid == null) return;
		store.add(winnerUuid, "auction_won", itemId, label, count, amount, null, ref);
	}

	/** The poster is told their order was delivered (goods are in the mailbox). */
	public void orderFilled(String buyerUuid, String itemId, String label, int count,
	                        long amount, String fillerName, String ref) {
		if (!cfg.chatNotifyMarket || buyerUuid == null) return;
		store.add(buyerUuid, "order_filled", itemId, label, count, amount, fillerName, ref);
	}

	/** A server-owned fixed-price listing was bought (web activity feed). */
	public void serverSale(String itemId, String label, int count, long amount,
	                       String buyerName, String ref) {
		serverActivity("server_sale", itemId, label, count, amount, buyerName, ref);
	}

	private void serverActivity(String type, String itemId, String label, int count,
	                            long amount, String fromName, String ref) {
		if (!cfg.webNotifyServerSales) return;
		store.add(MarketNoticeStore.SERVER, type, itemId, label, count, amount, fromName, ref);
	}

	private boolean throttled(String key, long nowMs) {
		int sec = Math.max(0, cfg.chatNotifyThrottleSeconds);
		if (sec <= 0) return false;
		Long last = lastByKey.get(key);
		if (last != null && nowMs - last < sec * 1000L) return true;
		lastByKey.put(key, nowMs);
		if (lastByKey.size() > 4_000) lastByKey.clear();
		return false;
	}
}