package studio.timeandtime.claimmap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.RegistryAccess;
import net.minecraft.world.item.ItemStack;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * In-game shop that sells the {@link ServerWarehouse} stock back to players.
 *
 * <p>The unit price is {@link PriceMath#warehouseUnitPrice} — the server buy
 * price times the configured multiplier (5 by default) — plus a surge that
 * grows with the units bought recently and decays over time, mirroring the
 * demand curve of {@link PriceService}. Buying reserves the units from the
 * warehouse, charges the buyer, and delivers the item(s) to the mailbox.
 *
 * <p>Money, mailbox and stock changes run under {@link Market#LOCK} on the
 * server thread; the web dashboard only calls the read-only price getters.
 */
public final class WarehouseShop {
	public enum Result {
		OK, INVALID_QTY, NO_PRICE, NOT_ENOUGH_STOCK, INSUFFICIENT, MAILBOX_FULL, FROZEN, DISABLED,
		OVERFLOW, IO_ERROR
	}

	public record BuyOutcome(Result result, String itemId, String label, int qty, long spent, long balance) {
	}

	private static final Gson GSON = new GsonBuilder().create();
	/** Surge pressure moves 5% per price-adjustment tick (same idea as PriceService). */
	private static final double DECAY_PER_TICK = 0.05;

	private final ServerWarehouse warehouse;
	private final PriceService prices;
	private final EconomyManager economy;
	private final MailboxManager mailbox;
	private final ClaimMapConfig cfg;
	private final Path file;
	private final LongSupplier now;

	private final Map<String, Integer> pressure = new HashMap<>();
	private final Map<String, Long> lastDecay = new HashMap<>();
	private volatile PurchaseTracker purchases;
	private volatile PriceHistoryStore history;
	private long refCounter;

	public WarehouseShop(ServerWarehouse warehouse, PriceService prices, EconomyManager economy,
	                     MailboxManager mailbox, ClaimMapConfig cfg, Path dir, LongSupplier now) {
		this.warehouse = warehouse;
		this.prices = prices;
		this.economy = economy;
		this.mailbox = mailbox;
		this.cfg = cfg;
		this.file = dir.resolve("warehouse-shop.json");
		this.now = now;
		load();
	}

	public void attachPurchases(PurchaseTracker purchases) {
		this.purchases = purchases;
	}

	/** Attaches the daily price-history writer so the warehouse price is charted too. */
	public void attachHistoryStore(PriceHistoryStore history) {
		this.history = history;
	}

	// ---- persistence --------------------------------------------------------

	private void load() {
		if (!Files.exists(file)) return;
		try {
			JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8))
					.getAsJsonObject();
			JsonObject p = root.getAsJsonObject("pressure");
			if (p != null) {
				for (Map.Entry<String, JsonElement> e : p.entrySet()) {
					if (e.getValue().isJsonPrimitive()) {
						pressure.put(PriceService.normalize(e.getKey()), Math.max(0, e.getValue().getAsInt()));
					}
				}
			}
			JsonObject d = root.getAsJsonObject("lastDecay");
			if (d != null) {
				for (Map.Entry<String, JsonElement> e : d.entrySet()) {
					if (e.getValue().isJsonPrimitive()) {
						lastDecay.put(PriceService.normalize(e.getKey()), e.getValue().getAsLong());
					}
				}
			}
		} catch (Exception e) {
			ClaimMap.LOGGER.warn("[timesmp] Could not read warehouse-shop.json ({}); starting with no surge",
					e.getMessage());
			pressure.clear();
			lastDecay.clear();
		}
	}

	private synchronized void writeFile() {
		JsonObject root = new JsonObject();
		root.addProperty("version", 1);
		JsonObject p = new JsonObject();
		for (Map.Entry<String, Integer> e : pressure.entrySet()) {
			if (e.getValue() > 0) p.addProperty(e.getKey(), e.getValue());
		}
		root.add("pressure", p);
		JsonObject d = new JsonObject();
		for (Map.Entry<String, Long> e : lastDecay.entrySet()) d.addProperty(e.getKey(), e.getValue());
		root.add("lastDecay", d);
		try {
			Path parent = file.getParent();
			if (parent != null) Files.createDirectories(parent);
			Path tmp = file.resolveSibling("warehouse-shop.json.tmp");
			Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			ClaimMap.LOGGER.error("[timesmp] Could not write warehouse-shop.json", e);
		}
	}

	// ---- pricing ------------------------------------------------------------

	/** Current units-bought pressure for an item (decays over time). */
	public synchronized int pressure(String itemId) {
		String id = PriceService.normalize(itemId);
		applyDecay(id, now.getAsLong());
		return pressure.getOrDefault(id, 0);
	}

	/** Extra percent over the base warehouse price, capped by the config. */
	public synchronized int surgePercent(String itemId) {
		long pct = (long) pressure(itemId) * cfg.warehouseShopSurgePerUnitPercent;
		return (int) Math.min(cfg.warehouseShopSurgeMaxPercent, pct);
	}

	/** Price for one unit in minor units; 0 when the item cannot be sold here. */
	public synchronized long unitPrice(String itemId) {
		String id = PriceService.normalize(itemId);
		if (id.isEmpty() || prices.isBlocked(id)) return 0L;
		OptionalLong sell = prices.sellPrice(id);
		if (sell.isEmpty()) return 0L;
		return PriceMath.warehouseUnitPrice(sell.getAsLong(), cfg.warehouseShopMultiplier, surgePercent(id));
	}

	/** Price for one unit scaled by a durability fraction (0..1). */
	public synchronized long unitPrice(String itemId, float durabilityFactor) {
		return PriceMath.scaleByDurability(unitPrice(itemId), durabilityFactor);
	}

	/**
	 * Price for one unit of a whole stack: the warehouse price scaled by the
	 * stack's remaining durability and its enchantment bonus. Used by the held-item
	 * overlay, which has the real stack rather than a stored row.
	 */
	public synchronized long unitPriceFor(ItemStack stack) {
		if (stack == null || stack.isEmpty()) return 0L;
		long base = unitPrice(ItemCodecs.idOf(stack));
		if (base < 1L) return 0L;
		long scaled = PriceMath.scaleByDurability(base, ItemCodecs.durabilityFactor(stack));
		if (scaled < 1L) return 0L;
		return PriceMath.applyPercent(scaled, 100L + EnchantPricing.bonusPercent(stack, cfg));
	}

	/** Price for one unit of a specific warehouse row, taking its durability and enchantments into account. */
	public synchronized long unitPrice(ServerWarehouse.Row row, RegistryAccess access) {
		if (row == null) return 0L;
		long base = unitPrice(row.itemId());
		if (base < 1L) return 0L;
		if (row.itemJson() == null || row.itemJson().isBlank() || access == null) return base;
		var decoded = ItemCodecs.decode(ServerWarehouse.deliveryJson(row.itemId(), row.itemJson()), access);
		if (decoded.isEmpty()) return base;
		long scaled = PriceMath.scaleByDurability(base, ItemCodecs.durabilityFactor(decoded.get()));
		if (scaled < 1L) return 0L;
		return PriceMath.applyPercent(scaled, 100L + EnchantPricing.bonusPercent(decoded.get(), cfg));
	}

	/** The enchantment bonus percent a row's price already includes (0 when none). */
	public synchronized int enchantBonusPercent(ServerWarehouse.Row row, RegistryAccess access) {
		return EnchantPricing.bonusPercent(row, access, cfg);
	}

	/** Total price for {@code qty} units, or {@link Long#MAX_VALUE} on overflow. */
	public long totalPrice(String itemId, int qty) {
		if (qty <= 0) return 0L;
		try {
			return Math.multiplyExact(unitPrice(itemId), (long) qty);
		} catch (ArithmeticException e) {
			return Long.MAX_VALUE;
		}
	}

	/** Largest quantity one purchase may take (the GUI offers 1..100). */
	public int maxBuyQty() {
		return Math.min(100, Math.max(1, cfg.shopMaxQtyPerTx));
	}

	/** One warehouse row by key, or null when it is gone. */
	public ServerWarehouse.Row find(String key) {
		return warehouse.find(key);
	}

	/** Total units of one item across every warehouse variant (0 = not stocked). */
	public int stockCount(String itemId) {
		String id = PriceService.normalize(itemId);
		if (id.isEmpty()) return 0;
		long total = 0;
		for (ServerWarehouse.Row row : warehouse.all()) {
			if (row.itemId().equals(id)) total += row.count();
		}
		return (int) Math.min(Integer.MAX_VALUE, total);
	}

	/** Items that can be bought from the warehouse right now. */
	public List<ServerWarehouse.Row> stock() {
		List<ServerWarehouse.Row> out = new ArrayList<>();
		for (ServerWarehouse.Row row : warehouse.all()) {
			if (row.count() <= 0) continue;
			String id = PriceService.normalize(row.itemId());
			if (!ItemRegistryAdapter.exists(id)) continue;
			if (prices.isBlocked(id)) continue;
			if (prices.sellPrice(id).isEmpty()) continue;
			out.add(row);
		}
		out.sort(Comparator.comparing(ServerWarehouse.Row::itemId).thenComparing(ServerWarehouse.Row::label));
		return out;
	}

	private synchronized boolean applyDecay(String id, long nowMs) {
		int current = pressure.getOrDefault(id, 0);
		if (current <= 0) return false;
		long last = lastDecay.getOrDefault(id, nowMs);
		if (nowMs <= last) return false;
		long elapsedMinutes = (nowMs - last) / 60_000L;
		// Surge only drops once per priceAdjustIntervalMinutes (2 hours by
		// default), by 5% per missed tick.
		long steps = elapsedMinutes / Math.max(1, cfg.priceAdjustIntervalMinutes);
		if (steps < 1) return false;
		int decay = (int) Math.max(1,
				Math.round(current * (1.0 - Math.pow(1.0 - DECAY_PER_TICK, steps))));
		int next = Math.max(0, current - decay);
		if (next == 0) {
			pressure.remove(id);
			lastDecay.remove(id);
		} else {
			pressure.put(id, next);
			lastDecay.put(id, nowMs);
		}
		return true;
	}

	/** Called from the price executor: lets the surge fade when nobody buys. */
	public void applyAllDecay() {
		Map<String, Double> changed = new HashMap<>();
		synchronized (this) {
			long nowMs = now.getAsLong();
			for (String id : new ArrayList<>(pressure.keySet())) {
				if (applyDecay(id, nowMs)) changed.put(id, Money.toEria(unitPrice(id)));
			}
		}
		if (changed.isEmpty()) return;
		writeFile();
		PriceHistoryStore store = history;
		if (store == null) return;
		long t = now.getAsLong();
		for (Map.Entry<String, Double> e : changed.entrySet()) {
			store.append(t, e.getKey(), 0.0, 0, 0.0, 0.0, e.getValue());
		}
	}

	/** Package-private so the pricing tests can feed demand without a live registry. */
	synchronized void recordPurchase(String itemId, int qty) {
		if (qty <= 0) return;
		String id = PriceService.normalize(itemId);
		long nowMs = now.getAsLong();
		applyDecay(id, nowMs);
		pressure.merge(id, qty, Integer::sum);
		lastDecay.put(id, nowMs);
		writeFile();
		PriceHistoryStore store = history;
		if (store != null) {
			store.append(nowMs, id, 0.0, 0, 0.0, 0.0, Money.toEria(unitPrice(id)));
		}
	}

	// ---- buying -------------------------------------------------------------

	/**
	 * Buys {@code qty} units from one warehouse row: reserve stock, charge the
	 * buyer, deliver to the mailbox. Any failure after the reservation releases
	 * the units, so a failed purchase changes nothing.
	 */
	public BuyOutcome buy(UUID buyer, String buyerName, String rowKey, int qty, RegistryAccess access) {
		int limit = maxBuyQty();
		if (buyer == null || rowKey == null || rowKey.isBlank() || qty < 1 || qty > limit) {
			return new BuyOutcome(Result.INVALID_QTY, "", "", 0, 0, buyer == null ? 0 : economy.balance(buyer));
		}
		synchronized (Market.LOCK) {
			long balance = economy.balance(buyer);
			if (economy.isDisabled() || mailbox.isDisabled()) {
				return new BuyOutcome(Result.DISABLED, "", "", 0, 0, balance);
			}
			if (economy.isFrozen(buyer)) return new BuyOutcome(Result.FROZEN, "", "", 0, 0, balance);

			ServerWarehouse.Row row = warehouse.find(rowKey);
			if (row == null || row.count() < qty) {
				return new BuyOutcome(Result.NOT_ENOUGH_STOCK, row == null ? "" : row.itemId(),
						row == null ? "" : row.label(), 0, 0, balance);
			}
			String itemId = PriceService.normalize(row.itemId());
			long unit = unitPrice(row, access);
			if (unit < 1L) return new BuyOutcome(Result.NO_PRICE, itemId, row.label(), 0, 0, balance);
			long total;
			try {
				total = Math.multiplyExact(unit, (long) qty);
			} catch (ArithmeticException e) {
				return new BuyOutcome(Result.OVERFLOW, itemId, row.label(), 0, 0, balance);
			}
			if (total > EconomyManager.MAX_MONEY) {
				return new BuyOutcome(Result.OVERFLOW, itemId, row.label(), 0, 0, balance);
			}

			String ref = "wh_" + now.getAsLong() + "_" + Long.toString(++refCounter, 36);
			List<MailboxManager.MailEntry> entries = buildEntries(row, itemId, qty, ref, access);
			if (entries.isEmpty()) return new BuyOutcome(Result.IO_ERROR, itemId, row.label(), 0, 0, balance);

			if (!warehouse.reserveRow(row.key(), qty, ref, "warehouse_shop")) {
				return new BuyOutcome(Result.NOT_ENOUGH_STOCK, itemId, row.label(), 0, 0, balance);
			}
			if (!mailbox.hasCapacity(buyer, entries.size())) {
				warehouse.release(ref);
				return new BuyOutcome(Result.MAILBOX_FULL, itemId, row.label(), 0, 0, balance);
			}
			TxResult charge = economy.withdraw(buyer, total, "warehouse.buy:" + itemId, ref);
			if (charge != TxResult.OK) {
				warehouse.release(ref);
				Result mapped = charge == TxResult.INSUFFICIENT ? Result.INSUFFICIENT
						: charge == TxResult.FROZEN ? Result.FROZEN : Result.IO_ERROR;
				return new BuyOutcome(mapped, itemId, row.label(), 0, 0, economy.balance(buyer));
			}

			List<String> added = new ArrayList<>();
			for (MailboxManager.MailEntry entry : entries) {
				if (!mailbox.add(buyer, entry)) {
					for (String id : added) mailbox.remove(buyer, id);
					economy.deposit(buyer, total, "warehouse.buy.refund:" + itemId, ref + "_refund");
					warehouse.release(ref);
					return new BuyOutcome(Result.IO_ERROR, itemId, row.label(), 0, 0, economy.balance(buyer));
				}
				added.add(entry.id());
			}
			warehouse.forget(ref);
			recordPurchase(itemId, qty);
			PurchaseTracker tracker = purchases;
			if (tracker != null) {
				tracker.record(buyer, buyerName, null, ConsignmentManager.SERVER, itemId, row.label(),
						qty, total, "warehouse", ref);
			}
			return new BuyOutcome(Result.OK, itemId, row.label(), qty, total, economy.balance(buyer));
		}
	}

	private List<MailboxManager.MailEntry> buildEntries(ServerWarehouse.Row row, String itemId, int qty,
	                                                    String ref, RegistryAccess access) {
		String deliveryJson = ServerWarehouse.deliveryJson(itemId, row.itemJson());
		var decoded = ItemCodecs.decode(deliveryJson, access);
		if (decoded.isEmpty()) return List.of();
		ItemStack base = decoded.get();
		int maxStack = Math.max(1, base.getMaxStackSize());
		List<MailboxManager.MailEntry> entries = new ArrayList<>();
		int remaining = qty;
		int index = 0;
		while (remaining > 0) {
			int count = Math.min(maxStack, remaining);
			ItemStack stack = base.copy();
			stack.setCount(count);
			String json = ItemCodecs.encode(stack, access);
			if (json == null) return List.of();
			entries.add(new MailboxManager.MailEntry("mb_wh_" + ref + "_" + index++, json, itemId, count,
					row.label(), "warehouse", now.getAsLong()));
			remaining -= count;
		}
		return entries;
	}
}
