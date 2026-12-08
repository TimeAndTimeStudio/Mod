package studio.timeandtime.claimmap;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Shows the sell price and the warehouse price of the item held in the main
 * hand on the action bar for a few seconds whenever the player selects a
 * priced item, then lets it disappear again.
 *
 * <p>Vanilla clients cannot render a tooltip the server injects, so this is
 * the server-only stand-in for "hover an item in the inventory and see what it
 * is worth". The line stays for {@code handPriceActionbarShowSeconds} (3 by
 * default) after which it is cleared, so it never permanently covers the
 * action bar. Selecting a different item shows its price again. The line is
 * also skipped while another overlay (teleport countdown, zone announcement,
 * spawn protection, world switch) owns the action bar.
 */
public final class HeldItemPriceTicker {
	private final ClaimMapConfig config;
	private final PriceService prices;
	private final ShopManager shop;
	private final WarehouseShop warehouseShop;
	/** Per-player visibility state of the price line. */
	private final Map<UUID, ShowState> states = new HashMap<>();

	private long lastRunMs;

	public HeldItemPriceTicker(ClaimMapConfig config, PriceService prices, ShopManager shop,
							   WarehouseShop warehouseShop) {
		this.config = config;
		this.prices = prices;
		this.shop = shop;
		this.warehouseShop = warehouseShop;
	}

	public void tick(MinecraftServer server) {
		long now = System.currentTimeMillis();
		long interval = Math.max(1, config.handPriceActionbarSeconds) * 1000L;
		if (now - lastRunMs < interval) return;
		lastRunMs = now;

		Map<UUID, ShowState> next = new HashMap<>();
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			ShowState s = states.get(p.getUUID());
			if (s != null) next.put(p.getUUID(), s);
		}
		states.clear();
		states.putAll(next);
		ActionBar.prune(states.keySet());

		if (!config.handPriceActionbarEnabled) {
			clearAll(server);
			return;
		}

		long showMs = Math.max(1, config.handPriceActionbarShowSeconds) * 1000L;
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			try {
				render(player, now, showMs);
			} catch (RuntimeException e) {
				ClaimMap.LOGGER.warn("[timesmp] Held-item price overlay failed for {}: {}",
						player.getScoreboardName(), e.getMessage());
			}
		}
	}

	private void render(ServerPlayer player, long now, long showMs) {
		if (ActionBar.busy(player.getUUID())) return;
		if (!player.isAlive()) return;

		String itemId = heldItemId(player);
		String line = itemId.isEmpty() ? null : lineFor(itemId);
		ShowState state = states.computeIfAbsent(player.getUUID(), k -> new ShowState());
		String action = state.update(itemId.isEmpty() ? null : itemId, line, now, showMs);
		if (action != null) ActionBar.sendPrice(player, action);
	}

	/** The held item's id, or an empty string when the hand is empty. */
	private static String heldItemId(ServerPlayer player) {
		ItemStack stack = player.getMainHandItem();
		if (stack == null || stack.isEmpty()) return "";
		return ItemCodecs.idOf(stack);
	}

	/** The overlay text, or {@code null} when there is nothing worth showing. */
	private String lineFor(String itemId) {
		if (itemId.isEmpty() || !ItemRegistryAdapter.exists(itemId) || prices.isBlocked(itemId)) {
			return null;
		}
		long sell = shop.sellUnitPrice(itemId);
		int stock = warehouseShop == null ? 0 : warehouseShop.stockCount(itemId);
		long warehouseUnit = warehouseShop == null || stock <= 0 ? 0L : warehouseShop.unitPrice(itemId);
		if (sell <= 0 && warehouseUnit <= 0) return null;
		return format(ItemRegistryAdapter.label(itemId), sell, warehouseUnit, stock, config.currencyName);
	}

	private void clearAll(MinecraftServer server) {
		if (states.isEmpty()) return;
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			ShowState s = states.get(player.getUUID());
			if (s != null && s.clear() != null) ActionBar.sendPrice(player, "");
		}
		states.clear();
	}

	/**
	 * One overlay line: {@code [ราคา] Diamond » ขาย 12.50 » คลัง 62.50 ×3}.
	 * Prices are minor units (1 eria = 100), formatted like every other screen.
	 */
	public static String format(String label, long sellUnits, long warehouseUnits, int stock, String currency) {
		StringBuilder sb = new StringBuilder(96);
		sb.append("§7[ราคา] §f").append(label);
		if (sellUnits > 0) {
			sb.append(" §8» §aขาย ").append(Money.format(sellUnits, currency));
		}
		if (warehouseUnits > 0 && stock > 0) {
			sb.append(" §8» §6คลัง ").append(Money.format(warehouseUnits, currency))
					.append(" §7×").append(stock);
		}
		return sb.toString();
	}

	/**
	 * Decides what to send to the action bar: the line when a newly selected
	 * item should be shown, {@code ""} when the line must be turned off, and
	 * {@code null} when nothing should be sent. Pure logic, unit-tested.
	 */
	static final class ShowState {
		/** Currently selected item id ({@code null} = nothing selectable). */
		private String key;
		/** Whether the line is on screen right now. */
		private boolean visible;
		/** When the current showing started. */
		private long shownAt;
		/** The line text currently associated with {@link #key}. */
		private String line;

		/**
		 * @param newKey  held item id, or {@code null} when there is no priced item
		 * @param newLine the price line for {@code newKey}, or {@code null}
		 * @param now     current time (ms)
		 * @param showMs  how long the line stays on screen
		 * @return text to send, or {@code null} to keep the bar untouched
		 */
		String update(String newKey, String newLine, long now, long showMs) {
			if (newKey == null || newLine == null) {
				// Nothing to show anymore: turn the line off once, if it is on.
				boolean wasVisible = visible;
				key = null;
				line = null;
				visible = false;
				shownAt = 0;
				return wasVisible ? "" : null;
			}
			if (!newKey.equals(key)) {
				// Newly selected item: show its price for showMs.
				key = newKey;
				line = newLine;
				visible = true;
				shownAt = now;
				return newLine;
			}
			if (!visible) {
				// Same item already shown and turned off; keep it off.
				line = newLine;
				return null;
			}
			boolean changed = !newLine.equals(line);
			line = newLine;
			if (now - shownAt >= showMs) {
				visible = false;
				shownAt = 0;
				return "";
			}
			// Still on screen: refresh the text only when the price moved.
			return changed ? newLine : null;
		}

		/** Turns the line off if it is on; {@code null} when there is nothing to clear. */
		String clear() {
			if (!visible) return null;
			visible = false;
			shownAt = 0;
			return "";
		}
	}
}
