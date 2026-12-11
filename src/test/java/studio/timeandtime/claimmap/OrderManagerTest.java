package studio.timeandtime.claimmap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderManagerTest {
	@TempDir
	Path tmp;

	private ClaimMapConfig cfg;
	private EconomyManager econ;
	private MailboxManager mailbox;
	private OrderManager orders;
	private long clock = 1_700_000_000_000L;

	private final UUID alice = UUID.fromString("11111111-1111-4111-8111-111111111111");
	private final UUID bob = UUID.fromString("22222222-2222-4222-8222-222222222222");
	private final UUID carol = UUID.fromString("33333333-3333-4333-8333-333333333333");

	private static final String ITEM = "{\"id\":\"minecraft:diamond\",\"count\":3}";

	@BeforeEach
	void setUp() {
		cfg = new ClaimMapConfig(tmp.resolve("timesmp.properties"));
		cfg.startingBalance = 10_000L; // whole eria -> 1,000,000 minor units
		econ = new EconomyManager(tmp, cfg, () -> clock);
		econ.load();
		econ.ensureAccount(alice);
		econ.ensureAccount(bob);
		econ.ensureAccount(carol);
		mailbox = new MailboxManager(tmp.resolve("mailbox.json"), () -> clock, 100);
		mailbox.load();
		orders = new OrderManager(tmp, cfg, econ, mailbox, () -> clock);
		orders.load();
		assertTrue(orders.validateEscrow());
	}

	private String post(UUID buyer, String name, int count, long price) {
		OrderManager.CreateOutcome o = orders.create(new OrderManager.CreatePlan(buyer.toString(), name,
				"minecraft:diamond", "Diamond", count, price, 0));
		assertEquals(OrderManager.Result.OK, o.result());
		assertNotNull(o.orderId());
		return o.orderId();
	}

	private static List<OrderManager.Delivery> deliver(int count) {
		return List.of(new OrderManager.Delivery(ITEM, "minecraft:diamond", count, "Diamond"));
	}

	@Test
	void createHoldsTheFullPrice() {
		long before = econ.balance(alice);
		String id = post(alice, "Alice", 5, 1000L);
		assertEquals(before - 5000L, econ.balance(alice));
		assertEquals(5000L, econ.escrowBalance(id));
		assertEquals(OrderManager.OPEN, orders.find(id).status);
	}

	@Test
	void insufficientFundsAreRejected() {
		OrderManager.CreateOutcome o = orders.create(new OrderManager.CreatePlan(alice.toString(), "Alice",
				"minecraft:diamond", "Diamond", 5, 1_000_000L, 0));
		assertEquals(OrderManager.Result.INSUFFICIENT, o.result());
		assertEquals(10_000L * Money.SCALE, econ.balance(alice));
	}

	@Test
	void fillPaysTheDelivererAndMailsTheItems() {
		String id = post(alice, "Alice", 5, 1000L);
		long bobBefore = econ.balance(bob);
		OrderManager.Result r = orders.fill(bob, "Bob", id, deliver(5));
		assertEquals(OrderManager.Result.OK, r);
		assertEquals(bobBefore + 5000L, econ.balance(bob));
		assertEquals(0L, econ.escrowBalance(id));
		assertEquals(OrderManager.FILLED, orders.find(id).status);
		assertEquals(bob.toString(), orders.find(id).filler);
		List<MailboxManager.MailEntry> mail = mailbox.list(alice);
		assertEquals(1, mail.size());
		assertEquals("minecraft:diamond", mail.get(0).itemId());
		assertEquals(5, mail.get(0).count());
	}

	@Test
	void thePosterCannotFillTheirOwnOrder() {
		String id = post(alice, "Alice", 5, 1000L);
		assertEquals(OrderManager.Result.OWN_ORDER, orders.fill(alice, "Alice", id, deliver(5)));
		assertEquals(5000L, econ.escrowBalance(id));
	}

	@Test
	void aWrongItemOrCountIsRejected() {
		String id = post(alice, "Alice", 5, 1000L);
		assertEquals(OrderManager.Result.ITEM_MISMATCH, orders.fill(bob, "Bob", id, deliver(4)));
		assertEquals(OrderManager.Result.ITEM_MISMATCH, orders.fill(bob, "Bob", id,
				List.of(new OrderManager.Delivery(ITEM, "minecraft:emerald", 5, "Emerald"))));
		assertEquals(5000L, econ.escrowBalance(id));
	}

	@Test
	void cancelRefundsThePoster() {
		long before = econ.balance(alice);
		String id = post(alice, "Alice", 5, 1000L);
		assertEquals(OrderManager.Result.OK, orders.cancel(alice, false, id));
		assertEquals(before, econ.balance(alice));
		assertEquals(0L, econ.escrowBalance(id));
		assertEquals(OrderManager.CANCELLED, orders.find(id).status);
	}

	@Test
	void aStrangerCannotCancel() {
		String id = post(alice, "Alice", 5, 1000L);
		assertEquals(OrderManager.Result.OWN_ORDER, orders.cancel(bob, false, id));
	}

	@Test
	void anAdminCanCancel() {
		String id = post(alice, "Alice", 5, 1000L);
		assertEquals(OrderManager.Result.OK, orders.cancel(carol, true, id));
		assertEquals(OrderManager.CANCELLED, orders.find(id).status);
		assertEquals(0L, econ.escrowBalance(id));
	}

	@Test
	void expiryRefundsThePoster() {
		long before = econ.balance(alice);
		String id = post(alice, "Alice", 5, 1000L);
		clock += OrderManager.DEFAULT_HOURS * 3_600_000L + 1000L;
		orders.closeExpired(clock);
		assertEquals(OrderManager.EXPIRED, orders.find(id).status);
		assertEquals(before, econ.balance(alice));
		assertEquals(0L, econ.escrowBalance(id));
	}

	@Test
	void theActiveOrderLimitIsEnforced() {
		for (int i = 0; i < OrderManager.MAX_ACTIVE_PER_PLAYER; i++) {
			post(alice, "Alice", 1, 100L);
		}
		OrderManager.CreateOutcome o = orders.create(new OrderManager.CreatePlan(alice.toString(), "Alice",
				"minecraft:diamond", "Diamond", 1, 100L, 0));
		assertEquals(OrderManager.Result.LIMIT_REACHED, o.result());
	}

	@Test
	void theBoardRoundTripsThroughDisk() {
		String id = post(alice, "Alice", 5, 1000L);
		OrderManager reloaded = new OrderManager(tmp, cfg, econ, mailbox, () -> clock);
		reloaded.load();
		assertTrue(reloaded.validateEscrow());
		OrderManager.Order o = reloaded.find(id);
		assertNotNull(o);
		assertEquals(5000L, o.total());
		assertFalse(reloaded.openOrders().isEmpty());
	}
}
