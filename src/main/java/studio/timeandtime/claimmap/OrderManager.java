package studio.timeandtime.claimmap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * Player "wanted" orders (order board). A poster states the item and unit
 * price they want, and the full price is held in escrow the moment the order
 * goes up. A different player who has the items delivers them and receives the
 * escrowed money; the goods go to the poster's mailbox, so an offline poster is
 * fine.
 *
 * <p>Orders never expire: they stay open until the poster cancels them or the
 * wanted amount is fully delivered. Delivery may be partial — a filler can hand
 * over some of the remaining units and is paid only for what they delivered, so
 * the escrow shrinks as the order fills.
 *
 * <p>Every money movement goes through {@link EconomyManager#apply}, exactly
 * like {@link AuctionManager}, so a create/deliver that cannot be paid changes
 * nothing. The escrow ids are the order ids, and money never touches
 * {@link Acct#SYSTEM} — orders therefore do not move the server income report.
 *
 * <p>No Minecraft dependency: items are opaque {@code itemJson} strings and
 * delivery is a list of {@link Delivery} rows.
 */
public final class OrderManager {
	public static final String OPEN = "OPEN";
	public static final String FILLED = "FILLED";
	public static final String CANCELLED = "CANCELLED";
	/** Legacy status from the old expiry system; orders no longer expire. */
	public static final String EXPIRED = "EXPIRED";

	/** One poster may hold this many OPEN orders at once. */
	public static final int MAX_ACTIVE_PER_PLAYER = 10;
	/** Hard cap on OPEN orders server-wide; the list is paged. */
	public static final int MAX_OPEN = 200;
	private static final long HISTORY_KEEP_MS = 30L * 24 * 60 * 60_000L;

	public enum Result {
		OK, NOT_FOUND, CLOSED, OWN_ORDER, INSUFFICIENT, FROZEN, DISABLED, IO_ERROR,
		LIMIT_REACHED, BAD_REQUEST, ITEM_MISMATCH, MAILBOX_FULL
	}

	public static final class Order {
		public String id;
		public String buyer;
		public String buyerName;
		public String itemId;
		public String label;
		public int count;
		/** How many units have already been handed over (partial fills allowed). */
		public int delivered;
		/** Price per unit, in minor units. */
		public long price;
		public long createdAt;
		/** Legacy field from the old expiry system; kept for reading old files, unused. */
		public long expiresAt;
		public String status = OPEN;
		public String filler;
		public String fillerName;
		public Long filledAt;
		public Long closedAt;

		public boolean isOpen() {
			return OPEN.equals(status);
		}

		/** Units still wanted (never negative). */
		public int remaining() {
			return Math.max(0, count - delivered);
		}

		public boolean isComplete() {
			return delivered >= count;
		}

		/** Total escrow for a fresh order: unit price times the wanted count. */
		public long total() {
			try {
				return Math.multiplyExact(price, (long) count);
			} catch (ArithmeticException e) {
				return Long.MAX_VALUE;
			}
		}

		/** Escrow still held: unit price times the units still wanted. */
		public long remainingEscrow() {
			return escrowFor(remaining());
		}

		/** Escrow for {@code units} units at this order's unit price. */
		public long escrowFor(int units) {
			try {
				return Math.multiplyExact(price, (long) Math.max(0, units));
			} catch (ArithmeticException e) {
				return Long.MAX_VALUE;
			}
		}
	}

	/** One carried stack handed over when an order is filled. */
	public record Delivery(String itemJson, String itemId, int count, String label) {
	}

	public record CreatePlan(String buyer, String buyerName, String itemId, String label, int count,
			long price, int hours) {
	}

	public record CreateOutcome(Result result, String orderId) {
	}

	private static final Gson GSON = new GsonBuilder().create();

	private final Path file;
	private final ClaimMapConfig cfg;
	private final EconomyManager economy;
	private final MailboxManager mailbox;
	private final LongSupplier now;
	private final List<Order> orders = new ArrayList<>();
	private volatile Board board;
	private volatile MarketNotifier notifier;
	private volatile boolean disabled;
	private long lastPruneMs;
	private int idCounter;

	public OrderManager(Path dir, ClaimMapConfig cfg, EconomyManager economy, MailboxManager mailbox,
			LongSupplier now) {
		this.file = dir.resolve("orders.json");
		this.cfg = cfg;
		this.economy = economy;
		this.mailbox = mailbox;
		this.now = now;
	}

	/**
	 * Receives order lifecycle events so the dashboard feed renderer can record
	 * a new card or update the existing one. Kept free of any Minecraft type so
	 * the manager stays unit-testable off the server.
	 */
	public interface Board {
		void onPosted(Order o);

		void onUpdated(Order o);
	}

	/** Wires the dashboard feed renderer; {@code null} disables board records. */
	public void attachBoard(Board board) {
		this.board = board;
	}

	/** Receives per-player notices (the poster is told when an order is filled). */
	public void attachNotifier(MarketNotifier notifier) {
		this.notifier = notifier;
	}

	private void posted(Order o) {
		Board b = board;
		if (b == null) return;
		try {
			b.onPosted(o);
		} catch (RuntimeException e) {
			ClaimMap.LOGGER.warn("[timesmp] Order board post failed for {}: {}", o.id, e.getMessage());
		}
	}

	private void updated(Order o) {
		Board b = board;
		if (b == null) return;
		try {
			b.onUpdated(o);
		} catch (RuntimeException e) {
			ClaimMap.LOGGER.warn("[timesmp] Order board update failed for {}: {}", o.id, e.getMessage());
		}
	}

	// ---- persistence --------------------------------------------------------

	public void load() {
		synchronized (Market.LOCK) {
			orders.clear();
			disabled = false;
			if (!Files.exists(file)) return;
			try {
				JsonObject root = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), JsonObject.class);
				if (root == null) throw new IllegalStateException("empty orders.json");
				long storedScale = root.has("scale") ? root.get("scale").getAsLong() : 1L;
				boolean needsScale = storedScale != Money.SCALE;
				JsonArray arr = root.getAsJsonArray("orders");
				if (arr != null) {
					for (JsonElement el : arr) {
						Order o = GSON.fromJson(el, Order.class);
						if (o == null || o.id == null || o.buyer == null || o.status == null
								|| o.itemId == null || o.count < 1) {
							throw new IllegalStateException("invalid order row");
						}
						if (needsScale) o.price = rescale(o.price, storedScale);
						orders.add(o);
					}
				}
				if (needsScale && !orders.isEmpty()) {
					ClaimMap.LOGGER.info("[timesmp] Migrating orders.json from scale {} to {}", storedScale, Money.SCALE);
					save();
				}
			} catch (Exception e) {
				corrupt("cannot read orders.json: " + e.getMessage());
				return;
			}
			pruneOld(now.getAsLong());
		}
		validateEscrow();
	}

	private static long rescale(long value, long fromScale) {
		if (fromScale == Money.SCALE) return value;
		if (fromScale <= 0) throw new IllegalStateException("bad money scale " + fromScale);
		try {
			return Math.multiplyExact(value, (long) Money.SCALE) / fromScale;
		} catch (ArithmeticException e) {
			throw new IllegalStateException("order amount too large at scale " + fromScale, e);
		}
	}

	private void corrupt(String why) {
		disabled = true;
		orders.clear();
		ClaimMap.LOGGER.error("[timesmp] ORDER BOARD DISABLED — orders.json: {}", why);
		try {
			Path target = file.resolveSibling(file.getFileName() + ".corrupt-" + now.getAsLong());
			Files.move(file, target, StandardCopyOption.REPLACE_EXISTING);
			ClaimMap.LOGGER.error("[timesmp] Moved damaged file to {}", target);
		} catch (IOException e) {
			ClaimMap.LOGGER.error("[timesmp] Could not move damaged orders.json aside", e);
		}
	}

	private void save() {
		try {
			JsonObject root = new JsonObject();
			root.addProperty("version", 1);
			root.addProperty("scale", Money.SCALE);
			JsonArray arr = new JsonArray();
			for (Order o : orders) arr.add(GSON.toJsonTree(o));
			root.add("orders", arr);
			Path parent = file.getParent();
			if (parent != null) Files.createDirectories(parent);
			Path tmp = file.resolveSibling("orders.json.tmp");
			Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			ClaimMap.LOGGER.error("[timesmp] Could not save orders.json", e);
		}
	}

	/**
	 * Checks that each OPEN order still has exactly the escrow for its
	 * outstanding units held. Runs after the economy loaded; a mismatch disables
	 * the board so no half-paid order can ever be filled.
	 */
	public boolean validateEscrow() {
		synchronized (Market.LOCK) {
			if (disabled) return false;
			for (Order o : orders) {
				long held = economy.escrowBalance(o.id);
				long expected = o.isOpen() ? o.remainingEscrow() : 0L;
				if (held != expected) {
					corrupt("escrow mismatch for " + o.id + " (held=" + held + ", expected=" + expected
							+ ", status=" + o.status + ")");
					return false;
				}
			}
			return true;
		}
	}

	// ---- queries ------------------------------------------------------------

	public boolean isDisabled() {
		return disabled;
	}

	public List<Order> all() {
		synchronized (Market.LOCK) {
			return List.copyOf(orders);
		}
	}

	public Order find(String id) {
		synchronized (Market.LOCK) {
			return byId(id);
		}
	}

	/** OPEN orders, newest first. Orders never expire. */
	public List<Order> openOrders() {
		synchronized (Market.LOCK) {
			List<Order> out = new ArrayList<>();
			for (Order o : orders) {
				if (o.isOpen()) out.add(o);
			}
			out.sort(Comparator.comparingLong((Order o) -> o.createdAt).reversed());
			return out;
		}
	}

	/** Every order posted by one player, newest first. */
	public List<Order> byBuyer(String buyerUuid) {
		List<Order> out = new ArrayList<>();
		synchronized (Market.LOCK) {
			for (Order o : orders) {
				if (o.buyer.equals(buyerUuid)) out.add(o);
			}
		}
		out.sort(Comparator.comparingLong((Order o) -> o.createdAt).reversed());
		return out;
	}

	// ---- create -------------------------------------------------------------

	/** Pure validation of a new order (no side effects). */
	public CreateOutcome planCreate(CreatePlan p) {
		if (p == null || p.buyer() == null || p.itemId() == null || p.itemId().isBlank()
				|| p.label() == null || p.count() < 1 || p.count() > 2304) {
			return new CreateOutcome(Result.BAD_REQUEST, null);
		}
		try {
			UUID.fromString(p.buyer());
		} catch (RuntimeException e) {
			return new CreateOutcome(Result.BAD_REQUEST, null);
		}
		if (p.price() < 1 || p.price() > EconomyManager.MAX_MONEY) {
			return new CreateOutcome(Result.BAD_REQUEST, null);
		}
		// Orders never expire, so any hours value is ignored.
		return new CreateOutcome(Result.OK, null);
	}

	/**
	 * Holds {@code price * count} from the poster and stores the OPEN order.
	 * The escrow id is the order id.
	 */
	public CreateOutcome create(CreatePlan p) {
		CreateOutcome plan = planCreate(p);
		if (plan.result() != Result.OK) return plan;
		synchronized (Market.LOCK) {
			if (disabled) return new CreateOutcome(Result.DISABLED, null);
			UUID buyer = UUID.fromString(p.buyer());
			if (economy.isFrozen(buyer)) return new CreateOutcome(Result.FROZEN, null);
			int active = 0;
			int open = 0;
			for (Order o : orders) {
				if (o.isOpen()) {
					open++;
					if (o.buyer.equals(p.buyer())) active++;
				}
			}
			if (active >= MAX_ACTIVE_PER_PLAYER) return new CreateOutcome(Result.LIMIT_REACHED, null);
			if (open >= MAX_OPEN) return new CreateOutcome(Result.LIMIT_REACHED, null);

			long nowMs = now.getAsLong();
			String id = newId();
			long total;
			try {
				total = Math.multiplyExact(p.price(), (long) p.count());
			} catch (ArithmeticException e) {
				return new CreateOutcome(Result.BAD_REQUEST, null);
			}
			if (total < 1 || total > EconomyManager.MAX_MONEY) {
				return new CreateOutcome(Result.BAD_REQUEST, null);
			}

			Order o = new Order();
			o.id = id;
			o.buyer = p.buyer();
			o.buyerName = p.buyerName();
			o.itemId = p.itemId();
			o.label = p.label();
			o.count = p.count();
			o.price = p.price();
			o.createdAt = nowMs;
			o.status = OPEN;
			o.delivered = 0;

			TxResult r = economy.apply(List.of(new Move(Acct.player(buyer), Acct.escrow(id), total,
					"order.escrow:" + id, id)), false);
			if (r == TxResult.INSUFFICIENT) return new CreateOutcome(Result.INSUFFICIENT, null);
			if (r == TxResult.FROZEN) return new CreateOutcome(Result.FROZEN, null);
			if (r != TxResult.OK) return new CreateOutcome(Result.IO_ERROR, null);

			orders.add(o);
			save();
			posted(o);
			return new CreateOutcome(Result.OK, id);
		}
	}

	// ---- fill ---------------------------------------------------------------

	/**
	 * Delivers (part of) an order: the goods go to the poster's mailbox, the
	 * filler is paid {@code price * delivered} from the escrow, and the order is
	 * marked FILLED once every unit has arrived — otherwise it stays OPEN with a
	 * larger {@link Order#delivered}. The caller has already removed the item
	 * stacks from the filler's inventory (the manager is Minecraft-free).
	 * Delivering more than the order still wants is rejected.
	 */
	public Result fill(UUID fillerUuid, String fillerName, String orderId, List<Delivery> items) {
		if (fillerUuid == null) return Result.BAD_REQUEST;
		synchronized (Market.LOCK) {
			if (disabled) return Result.DISABLED;
			Order o = byId(orderId);
			if (o == null) return Result.NOT_FOUND;
			if (!o.isOpen()) return Result.CLOSED;
			if (o.buyer.equals(fillerUuid.toString())) return Result.OWN_ORDER;
			if (items == null || items.isEmpty()) return Result.BAD_REQUEST;

			int delivering = 0;
			for (Delivery d : items) {
				if (d == null || d.itemJson() == null || d.count() < 1) return Result.BAD_REQUEST;
				if (!o.itemId.equals(d.itemId())) return Result.ITEM_MISMATCH;
				delivering += d.count();
			}
			if (delivering < 1 || delivering > o.remaining()) return Result.ITEM_MISMATCH;

			long nowMs = now.getAsLong();
			UUID buyer = UUID.fromString(o.buyer);
			if (mailbox.isDisabled()) return Result.IO_ERROR;

			// Mail ids stay unique across partial fills: the running delivered
			// count is the sequence base, and each fill advances it by at least
			// the number of mail rows it creates.
			List<String> mailIds = new ArrayList<>();
			int seq = o.delivered;
			for (Delivery d : items) {
				String mailId = "mb_ord_" + o.id + "_" + seq++;
				if (mailbox.exists(buyer, mailId)) {
					mailIds.add(mailId);
					continue;
				}
				boolean added = mailbox.add(buyer, new MailboxManager.MailEntry(mailId, d.itemJson(),
						d.itemId(), d.count(), d.label(), "order:" + o.id, nowMs));
				if (!added) {
					for (String undo : mailIds) mailbox.remove(buyer, undo);
					return Result.MAILBOX_FULL;
				}
				mailIds.add(mailId);
			}

			long payout = o.escrowFor(delivering);
			TxResult r = economy.apply(List.of(new Move(Acct.escrow(o.id), Acct.player(fillerUuid),
					payout, "order.payout:" + o.id, o.id)), true);
			if (r != TxResult.OK) {
				for (String undo : mailIds) mailbox.remove(buyer, undo);
				return Result.IO_ERROR;
			}

			o.delivered += delivering;
			if (o.isComplete()) {
				o.status = FILLED;
				o.filler = fillerUuid.toString();
				o.fillerName = fillerName;
				o.filledAt = nowMs;
				save();
				MarketNotifier n = notifier;
				if (n != null) {
					n.orderFilled(o.buyer, o.itemId, o.label, o.count, o.total(), safe(fillerName), o.id);
				}
			} else {
				save();
				MarketNotifier n = notifier;
				if (n != null) {
					n.orderFilled(o.buyer, o.itemId, o.label, delivering, payout, safe(fillerName), o.id);
				}
			}
			updated(o);
			return Result.OK;
		}
	}

	// ---- cancel / expire ----------------------------------------------------

	/** Cancels an OPEN order and refunds the poster. Admins may cancel any order. */
	public Result cancel(UUID actor, boolean admin, String orderId) {
		synchronized (Market.LOCK) {
			if (disabled) return Result.DISABLED;
			Order o = byId(orderId);
			if (o == null) return Result.NOT_FOUND;
			if (!o.isOpen()) return Result.CLOSED;
			if (actor != null && !admin && !o.buyer.equals(actor.toString())) return Result.OWN_ORDER;
			String reason = admin && actor != null && !o.buyer.equals(actor.toString())
					? "order.admin_cancel:" + o.id : "order.refund:" + o.id;
			long refund = o.remainingEscrow();
			TxResult r = economy.apply(List.of(new Move(Acct.escrow(o.id), Acct.player(UUID.fromString(o.buyer)),
					refund, reason, o.id)), true);
			if (r != TxResult.OK) return Result.IO_ERROR;
			o.status = CANCELLED;
			o.closedAt = now.getAsLong();
			save();
			updated(o);
			return Result.OK;
		}
	}

	// ---- maintenance --------------------------------------------------------

	/**
	 * Periodic maintenance. Orders never expire, so this only prunes old
	 * FILLED/CANCELLED rows from the history after {@link #HISTORY_KEEP_MS}.
	 * Idempotent and cheap to call every tick.
	 */
	public void pruneHistory(long nowMs) {
		synchronized (Market.LOCK) {
			if (disabled) return;
			if (nowMs - lastPruneMs > 3_600_000L) {
				lastPruneMs = nowMs;
				if (pruneOld(nowMs)) save();
			}
		}
	}

	private boolean pruneOld(long nowMs) {
		return orders.removeIf(o -> !o.isOpen() && o.closedAt != null && nowMs - o.closedAt > HISTORY_KEEP_MS);
	}

	private Order byId(String id) {
		if (id == null) return null;
		for (Order o : orders) {
			if (id.equals(o.id)) return o;
		}
		return null;
	}

	private String newId() {
		idCounter++;
		return "or_" + Long.toString(now.getAsLong(), 36) + "_" + Integer.toString(idCounter, 36);
	}

	private static String safe(String s) {
		return s == null || s.isBlank() ? "ผู้เล่น" : s;
	}
}
