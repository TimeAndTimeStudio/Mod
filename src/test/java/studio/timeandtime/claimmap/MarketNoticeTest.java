package studio.timeandtime.claimmap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MarketNoticeTest {

	private static ClaimMapConfig config() {
		return new ClaimMapConfig(Path.of("unused.properties"));
	}

	@Test
	void noticesPersistAndDeliveryIsIdempotent(@TempDir Path tmp) {
		ClaimMapConfig cfg = config();
		MarketNoticeStore store = new MarketNoticeStore(tmp, cfg, System::currentTimeMillis);
		store.load();

		MarketNoticeStore.Notice n = store.add("uuid-a", "market_sale", "minecraft:dirt", "Dirt",
				4, 350, "Buyer", "pm_1");
		assertFalse(n.delivered);
		assertEquals(1, store.pending("uuid-a").size());
		assertEquals(0, store.pending("uuid-b").size());

		store.markDelivered(List.of(n.id));
		assertEquals(0, store.pending("uuid-a").size());

		// Reload from disk: the delivered flag must survive.
		MarketNoticeStore again = new MarketNoticeStore(tmp, cfg, System::currentTimeMillis);
		again.load();
		assertEquals(0, again.pending("uuid-a").size());
		assertEquals(1, again.recent(10).size());
		assertTrue(again.recent(10).get(0).delivered);
	}

	@Test
	void serverNoticesNeverGoToChat(@TempDir Path tmp) {
		ClaimMapConfig cfg = config();
		MarketNoticeStore store = new MarketNoticeStore(tmp, cfg, System::currentTimeMillis);
		store.load();
		store.add(MarketNoticeStore.SERVER, "server_sale", "minecraft:iron_ingot", "Iron", 2, 500, "Buyer", "sm_1");

		assertEquals(0, store.pending(MarketNoticeStore.SERVER).size());
		assertTrue(store.undeliveredRecipients().isEmpty());
		assertEquals(1, store.recent(10).size());
		assertEquals("server_sale", store.recent(10).get(0).type);
	}

	@Test
	void deliveredNoticesArePrunedButUndeliveredAreKept(@TempDir Path tmp) {
		AtomicLong clock = new AtomicLong(1_000_000L);
		ClaimMapConfig cfg = config();
		cfg.marketNoticeKeepDays = 1;
		MarketNoticeStore store = new MarketNoticeStore(tmp, cfg, clock::get);
		store.load();

		MarketNoticeStore.Notice delivered = store.add("uuid-a", "market_sale", "minecraft:dirt", "Dirt",
				1, 100, "B", "pm_1");
		store.markDelivered(List.of(delivered.id));
		MarketNoticeStore.Notice pending = store.add("uuid-a", "auction_bid", "minecraft:dirt", "Dirt",
				1, 100, "B", "au_1");

		// Two days later, only the delivered one is old enough to prune.
		clock.addAndGet(2L * 86_400_000L);
		MarketNoticeStore reloaded = new MarketNoticeStore(tmp, cfg, clock::get);
		reloaded.load();
		List<MarketNoticeStore.Notice> recent = reloaded.recent(10);
		assertEquals(1, recent.size());
		assertEquals(pending.id, recent.get(0).id);
	}

	@Test
	void notifierRespectsFlagsAndThrottle(@TempDir Path tmp) {
		AtomicLong clock = new AtomicLong(5_000_000L);
		ClaimMapConfig cfg = config();
		cfg.chatNotifyThrottleSeconds = 10;
		MarketNoticeStore store = new MarketNoticeStore(tmp, cfg, clock::get);
		store.load();
		MarketNotifier notifier = new MarketNotifier(store, cfg, clock::get);

		notifier.marketSale("uuid-a", "minecraft:dirt", "Dirt", 1, 100, "B", "pm_1");
		notifier.marketSale("uuid-a", "minecraft:dirt", "Dirt", 1, 100, "B", "pm_1");
		assertEquals(1, store.pending("uuid-a").size(), "second identical sale is throttled");

		clock.addAndGet(11_000L);
		notifier.marketSale("uuid-a", "minecraft:dirt", "Dirt", 1, 100, "B", "pm_1");
		assertEquals(2, store.pending("uuid-a").size());

		cfg.chatNotifyMarket = false;
		notifier.marketSale("uuid-a", "minecraft:dirt", "Dirt", 1, 100, "B", "pm_2");
		assertEquals(2, store.pending("uuid-a").size(), "disabled market alerts add nothing");

		notifier.auctionOutbid("uuid-b", "minecraft:dirt", "Dirt", 1, 200, "au_1");
		assertEquals(1, store.pending("uuid-b").size());
	}

	@Test
	void serverSaleBecomesWebActivityAndHonoursFlag(@TempDir Path tmp) {
		ClaimMapConfig cfg = config();
		MarketNoticeStore store = new MarketNoticeStore(tmp, cfg, System::currentTimeMillis);
		store.load();
		MarketNotifier notifier = new MarketNotifier(store, cfg, System::currentTimeMillis);

		notifier.serverSale("minecraft:iron_ingot", "Iron", 3, 750, "Buyer", "sm_9");
		assertEquals(1, store.recent(10).size());
		assertEquals(MarketNoticeStore.SERVER, store.recent(10).get(0).to);

		cfg.webNotifyServerSales = false;
		notifier.serverSale("minecraft:iron_ingot", "Iron", 3, 750, "Buyer", "sm_10");
		assertEquals(1, store.recent(10).size());
	}
}