package studio.timeandtime.claimmap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerMarketTest {
	@TempDir
	Path tmp;

	private ClaimMapConfig cfg;
	private EconomyManager econ;
	private MailboxManager mailbox;
	private ServerWarehouse warehouse;
	private ServerMarket market;
	private AuctionManager auctions;
	private ConsignmentManager consignments;
	private WarehouseAdminService admin;
	private long clock = 1_700_000_000_000L;

	private final UUID bob = UUID.fromString("22222222-2222-4222-8222-222222222222");
	private static final String ITEM_ID = "minecraft:diamond";

	@BeforeEach
	void setUp() {
		cfg = new ClaimMapConfig(tmp.resolve("timesmp.properties"));
		cfg.startingBalance = 1000L;
		cfg.auctionFeePercent = 5;
		cfg.auctionDefaultHours = 24;
		econ = new EconomyManager(tmp, cfg, () -> clock);
		econ.load();
		econ.ensureAccount(bob);
		mailbox = new MailboxManager(tmp.resolve("mailbox.json"), () -> clock, 100);
		mailbox.load();
		warehouse = new ServerWarehouse(tmp.resolve("market"), cfg, () -> clock);
		market = new ServerMarket(tmp.resolve("market"), cfg, econ, mailbox, warehouse, () -> clock);
		market.load();
		auctions = new AuctionManager(tmp, cfg, econ, mailbox, () -> clock);
		auctions.load();
		consignments = new ConsignmentManager(tmp, () -> clock);
		consignments.load();
		auctions.attachConsignments(consignments);
		admin = new WarehouseAdminService(warehouse, market, auctions, consignments, null);
	}

	private void seed(int count) {
		warehouse.depositStack(null, ITEM_ID, count, "Diamond", "test", "seed");
	}

	private long stock() {
		ServerWarehouse.Row row = warehouse.find(ITEM_ID);
		return row == null ? 0 : row.count();
	}

	@Test
	void sellReservesStockAndBuyDelivers() {
		seed(10);
		long bobBefore = econ.balance(bob);
		long systemBefore = econ.systemNet();

		ServerMarket.CreateOutcome created = market.create(ITEM_ID, ITEM_ID, null, "Diamond", 4, 250);
		assertEquals(ServerMarket.Result.OK, created.result());
		assertNotNull(created.listingId());
		assertEquals(6, stock(), "listing units leave the warehouse");

		assertEquals(ServerMarket.Result.OK, market.buy(bob, "Bob", created.listingId()));
		assertEquals(bobBefore - 250, econ.balance(bob));
		assertEquals(systemBefore + 250, econ.systemNet(), "server gets the full price (no fee)");
		assertEquals(1, mailbox.count(bob));
		assertEquals(ServerMarket.SOLD, market.find(created.listingId()).status);
		assertTrue(market.find(created.listingId()).itemDelivered);
	}

	@Test
	void cancelReturnsReservedUnits() {
		seed(5);
		ServerMarket.CreateOutcome created = market.create(ITEM_ID, ITEM_ID, null, "Diamond", 5, 100);
		assertEquals(ServerMarket.Result.OK, created.result());
		assertNull(warehouse.find(ITEM_ID));

		assertEquals(ServerMarket.Result.OK, market.cancel(true, created.listingId()));
		assertEquals(5, stock(), "all reserved units return to the warehouse");
		assertEquals(ServerMarket.CANCELLED, market.find(created.listingId()).status);
	}

	@Test
	void shortStockIsRejectedWithoutSideEffects() {
		seed(2);
		ServerMarket.CreateOutcome created = market.create(ITEM_ID, ITEM_ID, null, "Diamond", 5, 100);
		assertEquals(ServerMarket.Result.INSUFFICIENT, created.result());
		assertEquals(2, stock());
		assertTrue(market.all().isEmpty());
	}

	@Test
	void adminServiceAuctionAndCancelRoundTripStock() {
		seed(4);
		WarehouseAdminService.Outcome out = admin.auction(ITEM_ID, 2, 100, 300L, 24,
				"web:127.0.0.1", "127.0.0.1");
		assertTrue(out.ok(), out.message());
		assertNotNull(out.id());
		assertEquals(2, stock(), "auctioned units leave the warehouse");

		AuctionManager.Auction auction = auctions.find(out.id());
		assertNotNull(auction);
		assertTrue(auction.serverOwned);

		WarehouseAdminService.Outcome cancelled = admin.cancel("auction", out.id(),
				"web:127.0.0.1", "127.0.0.1");
		assertTrue(cancelled.ok(), cancelled.message());
		assertEquals(4, stock(), "cancelled auction returns to plain stock");
		assertTrue(consignments.pending().isEmpty(), "no item stranded in consignments");
	}

	@Test
	void adminServiceListingSellAndCancel() {
		seed(3);
		WarehouseAdminService.Outcome sold = admin.sell(ITEM_ID, 3, 50, "web:127.0.0.1", "127.0.0.1");
		assertTrue(sold.ok(), sold.message());
		assertNotNull(sold.id());
		assertEquals(0, stock());

		WarehouseAdminService.Outcome cancelled = admin.cancel("listing", sold.id(),
				"web:127.0.0.1", "127.0.0.1");
		assertTrue(cancelled.ok(), cancelled.message());
		assertEquals(3, stock());
	}
}