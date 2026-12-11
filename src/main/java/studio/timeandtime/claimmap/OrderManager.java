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
	public static final String EXPIRED = "EXPIRED";

	/** An order lives a week unless the poster cancels it earlier. */
	public static final int DEFAULT_HOURS = 7 * 24;
	public static final int MAX_HOURS = 30 * 24;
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
		/** Price per unit, in minor units. */
		public long price;
		public long createdAt;
		public long expiresAt;
		public String status = OPEN;
		public String filler;
		public String fillerName;
		public Long filledAt;
		public Long closedAt;
		/** Id of the Discord order-board message, so later changes edit the same card. */
		public String discordMessageId;

		public boolean isOpen() {
			return OPEN.equals(status);
		}

		/** Total escrow for this order: unit price times the wanted count. */
		public long total() {
			try {
				return Math.multiplyExact(price, (long) count);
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
	 * Receives order lifecycle events so an external renderer (the Discord
	 * order board) can post a new card or edit the existing one. Kept free of
	 * any Minecraft type so the manager stays unit-testable off the server.
	 */
	public interface Board {
		void onPosted(Order o);

		void onUpdated(Order o);
	}

	/** Wires the Discord order board; {@code null} disables board notifications. */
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

	/**
	 * Stores the Discord message id backing an order card and persists it, so
	 * later status changes edit the same message even after a restart.
	 */
	public void setDiscordMessageId(String orderId, String messageId) {
		if (messageId == null || messageId.isBlank()) return;
		synchronized (Market.LOCK) {
			Order o = byId(orderId);
			if (o == null) return;
			o.discordMessageId = messageId;
			save();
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
	 * Checks that each OPEN order still has exactly its full escrow held. Runs
	 * after the economy loaded; a mismatch disables the board so no half-paid
	 * order can ever be filled.
	 */
	public boolean validateEscrow() {
		synchronized (Market.LOCK) {
			if (disabled) return false;
			for (Order o : orders) {
				long held = economy.escrowBalance(o.id);
				long expected = o.isOpen() ? o.total() : 0L;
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

	/** OPEN orders that have not passed their deadline, newest first. */
	public List<Order> openOrders() {
		long nowMs = now.getAsLong();
		synchronized (Market.LOCK) {
			List<Order> out = new ArrayList<>();
			for (Order o : orders) {
				if (o.isOpen() && nowMs < o.expiresAt) out.add(o);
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
		int hours = p.hours() <= 0 ? DEFAULT_HOURS : p.hours();
		if (hours < 1 || hours > MAX_HOURS) return new CreateOutcome(Result.BAD_REQUEST, null);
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

			int hours = p.hours() <= 0 ? DEFAULT_HOURS : p.hours();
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
			o.expiresAt = nowMs + hours * 3_600_000L;
			o.status = OPEN;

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
	 * Delivers an order: the goods go to the poster's mailbox, the escrow is
	 * paid to the filler, and the order becomes FILLED. The caller has already
	 * removed the item stacks from the filler's inventory (the manager is
	 * Minecraft-free); exactly {@code order.count} units must be delivered.
	 */
	public Result fill(UUID fillerUuid, String fillerName, String orderId, List<Delivery> items) {
		if (fillerUuid == null) return Result.BAD_REQUEST;
		synchronized (Market.LOCK) {
			if (disabled) return Result.DISABLED;
			Order o = byId(orderId);
			if (o == null) return Result.NOT_FOUND;
			long nowMs = now.getAsLong();
			if (!o.isOpen() || nowMs >= o.expiresAt) return Result.CLOSED;
			if (o.buyer.equals(fillerUuid.toString())) return Result.OWN_ORDER;
			if (items == null || items.isEmpty()) return Result.BAD_REQUEST;

			int delivered = 0;
			for (Delivery d : items) {
				if (d == null || d.itemJson() == null || d.count() < 1) return Result.BAD_REQUEST;
				if (!o.itemId.equals(d.itemId())) return Result.ITEM_MISMATCH;
				delivered += d.count();
			}
			if (delivered != o.count) return Result.ITEM_MISMATCH;

			UUID buyer = UUID.fromString(o.buyer);
			if (mailbox.isDisabled()) return Result.IO_ERROR;

			List<String> mailIds = new ArrayList<>();
			int index = 0;
			for (Delivery d : items) {
				String mailId = "mb_ord_" + o.id + "_" + index++;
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

			TxResult r = economy.apply(List.of(new Move(Acct.escrow(o.id), Acct.player(fillerUuid),
					o.total(), "order.payout:" + o.id, o.id)), true);
			if (r != TxResult.OK) {
				for (String undo : mailIds) mailbox.remove(buyer, undo);
				return Result.IO_ERROR;
			}

			o.status = FILLED;
			o.filler = fillerUuid.toString();
			o.fillerName = fillerName;
			o.filledAt = nowMs;
			save();
			MarketNotifier n = notifier;
			if (n != null) {
				n.orderFilled(o.buyer, o.itemId, o.label, o.count, o.total(), safe(fillerName), o.id);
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
			TxResult r = economy.apply(List.of(new Move(Acct.escrow(o.id), Acct.player(UUID.fromString(o.buyer)),
					o.total(), reason, o.id)), true);
			if (r != TxResult.OK) return Result.IO_ERROR;
			o.status = CANCELLED;
			o.closedAt = now.getAsLong();
			save();
			updated(o);
			return Result.OK;
		}
	}

	/** Refunds and closes OPEN orders past their deadline. Idempotent. */
	public void closeExpired(long nowMs) {
		synchronized (Market.LOCK) {
			if (disabled) return;
			boolean changed = false;
			for (Order o : orders) {
				if (o.isOpen() && nowMs >= o.expiresAt) {
					TxResult r = economy.apply(List.of(new Move(Acct.escrow(o.id), Acct.player(UUID.fromString(o.buyer)),
							o.total(), "order.refund:" + o.id, o.id)), true);
					if (r != TxResult.OK) {
						ClaimMap.LOGGER.error("[timesmp] Order refund failed for {} ({}); retrying next tick", o.id, r);
						continue;
					}
					o.status = EXPIRED;
					o.closedAt = nowMs;
					changed = true;
					updated(o);
				}
			}
			if (changed) save();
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
