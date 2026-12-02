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
 * Server-owned fixed-price listings backed by the {@link ServerWarehouse}.
 *
 * <p>Unlike {@link PlayerMarket} (player to player), the seller is the server.
 * Creating a listing reserves its units from the warehouse; buying moves money
 * from the player to {@code Acct.SYSTEM} with reason
 * {@code market.server_sale:<id>} (no fee) and delivers the item to the buyer's
 * mailbox. Cancelling returns the reserved units to the warehouse.
 */
public final class ServerMarket {
	public static final String ACTIVE = "ACTIVE";
	public static final String SOLD = "SOLD";
	public static final String CANCELLED = "CANCELLED";

	private static final long HISTORY_KEEP_MS = 7L * 24 * 60 * 60_000L;

	public enum Result {
		OK, NOT_FOUND, CLOSED, INSUFFICIENT, FROZEN, DISABLED, IO_ERROR, BAD_REQUEST
	}

	public static final class Listing {
		public String id;
		public String itemId;
		public String itemJson;
		public String label;
		public int count;
		public long price;
		public long createdAt;
		public String status = ACTIVE;
		public String buyer;
		public String buyerName;
		public Long closedAt;
		public boolean itemDelivered;

		public boolean isActive() {
			return ACTIVE.equals(status);
		}
	}

	public record CreateOutcome(Result result, String listingId) {
	}

	private static final Gson GSON = new GsonBuilder().create();

	private final Path file;
	private final ClaimMapConfig cfg;
	private final EconomyManager economy;
	private final MailboxManager mailbox;
	private final ServerWarehouse warehouse;
	private final LongSupplier now;
	private final List<Listing> listings = new ArrayList<>();
	private volatile boolean disabled;
	private volatile MarketNotifier notifier;
	private long lastPruneMs;
	private int idCounter;

	public ServerMarket(Path dir, ClaimMapConfig cfg, EconomyManager economy, MailboxManager mailbox,
	                    ServerWarehouse warehouse, LongSupplier now) {
		this.file = dir.resolve("server-listings.json");
		this.cfg = cfg;
		this.economy = economy;
		this.mailbox = mailbox;
		this.warehouse = warehouse;
		this.now = now;
	}

	// ---- persistence --------------------------------------------------------

	public void load() {
		synchronized (Market.LOCK) {
			listings.clear();
			disabled = false;
			if (!Files.exists(file)) return;
			try {
				JsonObject root = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), JsonObject.class);
				if (root == null) throw new IllegalStateException("empty server-listings.json");
				long storedScale = root.has("scale") ? root.get("scale").getAsLong() : 1L;
				boolean needsScale = storedScale != Money.SCALE;
				JsonArray arr = root.getAsJsonArray("listings");
				if (arr != null) {
					for (JsonElement el : arr) {
						Listing l = GSON.fromJson(el, Listing.class);
						if (l == null || l.id == null || l.itemId == null || l.status == null
								|| l.count < 1 || l.price < 1) {
							throw new IllegalStateException("invalid server listing row");
						}
						if (needsScale) l.price = rescale(l.price, storedScale);
						listings.add(l);
					}
				}
				if (needsScale && !listings.isEmpty()) save();
			} catch (Exception e) {
				disabled = true;
				listings.clear();
				ClaimMap.LOGGER.error("[timesmp] SERVER MARKET DISABLED — server-listings.json: {}", e.getMessage());
				try {
					Files.move(file, file.resolveSibling(file.getFileName() + ".corrupt-" + now.getAsLong()),
							StandardCopyOption.REPLACE_EXISTING);
				} catch (IOException ignored) {
				}
			}
			pruneOld(now.getAsLong());
		}
	}

	private static long rescale(long value, long fromScale) {
		if (fromScale == Money.SCALE) return value;
		if (fromScale <= 0) throw new IllegalStateException("bad money scale " + fromScale);
		return Math.multiplyExact(value, (long) Money.SCALE) / fromScale;
	}

	private void save() {
		try {
			JsonObject root = new JsonObject();
			root.addProperty("version", 1);
			root.addProperty("scale", Money.SCALE);
			JsonArray arr = new JsonArray();
			for (Listing l : listings) arr.add(GSON.toJsonTree(l));
			root.add("listings", arr);
			Path parent = file.getParent();
			if (parent != null) Files.createDirectories(parent);
			Path tmp = file.resolveSibling("server-listings.json.tmp");
			Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			ClaimMap.LOGGER.error("[timesmp] Could not save server-listings.json", e);
		}
	}

	// ---- queries ------------------------------------------------------------

	public boolean isDisabled() {
		return disabled;
	}

	public void attachNotifier(MarketNotifier notifier) {
		this.notifier = notifier;
	}

	public List<Listing> all() {
		synchronized (Market.LOCK) {
			return List.copyOf(listings);
		}
	}

	public Listing find(String id) {
		synchronized (Market.LOCK) {
			return byId(id);
		}
	}

	// ---- create / buy / cancel ---------------------------------------------

	/**
	 * Reserves {@code qty} units from the warehouse row {@code key} and opens a
	 * fixed-price listing. Fails without changing anything when stock is short.
	 */
	public CreateOutcome create(String key, String itemId, String itemJson, String label, int qty, long price) {
		if (key == null || key.isBlank() || itemId == null || itemId.isBlank()
				|| qty < 1 || price < 1 || price > EconomyManager.MAX_MONEY) {
			return new CreateOutcome(Result.BAD_REQUEST, null);
		}
		synchronized (Market.LOCK) {
			if (disabled) return new CreateOutcome(Result.DISABLED, null);
			String id = newId();
			if (!warehouse.reserveRow(key, qty, id, "sell")) {
				return new CreateOutcome(Result.INSUFFICIENT, null);
			}
			Listing l = new Listing();
			l.id = id;
			l.itemId = itemId;
			l.itemJson = itemJson;
			l.label = label;
			l.count = qty;
			l.price = price;
			l.createdAt = now.getAsLong();
			l.status = ACTIVE;
			listings.add(l);
			save();
			return new CreateOutcome(Result.OK, id);
		}
	}

	public Result buy(UUID buyer, String buyerName, String listingId) {
		synchronized (Market.LOCK) {
			if (disabled) return Result.DISABLED;
			Listing l = byId(listingId);
			if (l == null) return Result.NOT_FOUND;
			if (!l.isActive()) return Result.CLOSED;
			if (economy.isFrozen(buyer)) return Result.FROZEN;
			economy.ensureAccount(buyer);
			if (!mailbox.hasCapacity(buyer, 1)) return Result.IO_ERROR;

			TxResult r = economy.apply(List.of(new Move(Acct.player(buyer), Acct.SYSTEM,
					l.price, "market.server_sale:" + l.id, l.id)), true);
			if (r == TxResult.INSUFFICIENT) return Result.INSUFFICIENT;
			if (r == TxResult.NO_ACCOUNT) return Result.NOT_FOUND;
			if (r != TxResult.OK) return Result.IO_ERROR;

			l.status = SOLD;
			l.buyer = buyer.toString();
			l.buyerName = buyerName;
			l.closedAt = now.getAsLong();
			deliver(l, buyer);
			warehouse.forget(l.id);
			save();
			MarketNotifier n = notifier;
			if (n != null) n.serverSale(l.itemId, l.label, l.count, l.price, buyerName, l.id);
			return Result.OK;
		}
	}

	public Result cancel(boolean admin, String listingId) {
		synchronized (Market.LOCK) {
			if (disabled) return Result.DISABLED;
			Listing l = byId(listingId);
			if (l == null) return Result.NOT_FOUND;
			if (!l.isActive()) return Result.CLOSED;
			l.status = CANCELLED;
			l.closedAt = now.getAsLong();
			warehouse.release(l.id);
			save();
			return Result.OK;
		}
	}

	private boolean deliver(Listing l, UUID to) {
		String mailId = "mb_sm_" + l.id;
		if (mailbox.exists(to, mailId)) {
			l.itemDelivered = true;
			return true;
		}
		boolean ok = mailbox.add(to, new MailboxManager.MailEntry(
				mailId, ServerWarehouse.deliveryJson(l.itemId, l.itemJson), l.itemId, l.count, l.label,
				"server-market:" + l.id, now.getAsLong()));
		if (ok) l.itemDelivered = true;
		return ok;
	}

	/** Retries delivery for sold listings whose mailbox was full. */
	public void retryPending() {
		synchronized (Market.LOCK) {
			if (disabled) return;
			boolean changed = false;
			for (Listing l : listings) {
				if (l.isActive() || l.itemDelivered || !SOLD.equals(l.status) || l.buyer == null) continue;
				if (deliver(l, UUID.fromString(l.buyer))) changed = true;
			}
			if (changed) save();
			long nowMs = now.getAsLong();
			if (nowMs - lastPruneMs > 3_600_000L) {
				lastPruneMs = nowMs;
				if (pruneOld(nowMs)) save();
			}
		}
	}

	private Listing byId(String id) {
		if (id == null) return null;
		for (Listing l : listings) if (l.id.equals(id)) return l;
		return null;
	}

	private boolean pruneOld(long nowMs) {
		return listings.removeIf(l -> !l.isActive() && l.closedAt != null
				&& nowMs - l.closedAt > HISTORY_KEEP_MS);
	}

	private String newId() {
		idCounter++;
		return "sm_" + Long.toString(now.getAsLong(), 36) + "_" + Integer.toString(idCounter, 36);
	}
}