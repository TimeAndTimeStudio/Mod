package studio.timeandtime.claimmap;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

/**
 * Closes ended auctions, retries pending deliveries and flushes market notices
 * once per second on the server thread (PHASES.md 6.4). Everything is
 * idempotent, so a missed tick or a restart is harmless.
 */
public final class AuctionTicker {
	private final AuctionManager auctions;
	private final PlayerMarket market;
	private final MarketNoticeDelivery notices;
	private int ticks;

	public AuctionTicker(AuctionManager auctions, PlayerMarket market) {
		this(auctions, market, null);
	}

	public AuctionTicker(AuctionManager auctions, PlayerMarket market, MarketNoticeDelivery notices) {
		this.auctions = auctions;
		this.market = market;
		this.notices = notices;
	}

	public void register() {
		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (++ticks % 20 != 0) return;
			try {
				auctions.closeExpired(System.currentTimeMillis());
				market.retryPending();
				if (notices != null) notices.deliverPending(server);
			} catch (RuntimeException e) {
				ClaimMap.LOGGER.error("[timesmp] Auction settle tick failed", e);
			}
		});
	}
}