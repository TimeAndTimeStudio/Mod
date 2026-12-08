package studio.timeandtime.claimmap;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Shows the sell price and the warehouse price of the item held in the main
 * hand on the action bar, refreshed every {@code handPriceActionbarSeconds}.
 *
 * <p>Vanilla clients cannot render a tooltip the server injects, so this is
 * the server-only stand-in for "hover an item in the inventory and see what it
 * is worth". The line is skipped while another overlay (teleport countdown,
 * zone announcement, spawn protection, world switch) owns the action bar, and
 * it is cleared once when the hand is empty or holds something priceless.
 */
public final class HeldItemPriceTicker {
	private final ClaimMapConfig config;
	private final PriceService prices;
	private final ShopManager shop;
	private final WarehouseShop warehouseShop;
	/** Last line shown per player, so an empty hand only clears once. */
	private final Map<UUID, String> lastLine = new HashMap<>();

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

		Set<UUID> online = new HashSet<>();
		for (ServerPlayer p : server.getPlayerList().getPlayers()) online.add(p.getUUID());
		ActionBar.prune(online);
		lastLine.keySet().retainAll(online);

		if (!config.handPriceActionbarEnabled) {
			clearAll(server);
			return;
		}

		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			try {
				render(player);
			} catch (RuntimeException e) {
				ClaimMap.LOGGER.warn("[timesmp] Held-item price overlay failed for {}: {}",
						player.getScoreboardName(), e.getMessage());
			}
		}
	}

	private void render(ServerPlayer player) {
		UUID uuid = player.getUUID();
		if (ActionBar.busy(uuid)) return;
		if (!player.isAlive()) return;

		String line = lineFor(player);
		if (line == null) {
			if (lastLine.remove(uuid) != null) ActionBar.sendPrice(player, "");
			return;
		}
		ActionBar.sendPrice(player, line);
		lastLine.put(uuid, line);
	}

	/** The overlay text, or {@code null} when there is nothing worth showing. */
	private String lineFor(ServerPlayer player) {
		ItemStack stack = player.getMainHandItem();
		if (stack == null || stack.isEmpty()) return null;
		String itemId = ItemCodecs.idOf(stack);
		if (itemId.isEmpty() || !ItemRegistryAdapter.exists(itemId) || prices.isBlocked(itemId)) return null;

		long sell = shop.sellUnitPrice(itemId);
		int stock = warehouseShop == null ? 0 : warehouseShop.stockCount(itemId);
		long warehouseUnit = warehouseShop == null || stock <= 0 ? 0L : warehouseShop.unitPrice(itemId);
		if (sell <= 0 && warehouseUnit <= 0) return null;

		return format(ItemRegistryAdapter.label(itemId), sell, warehouseUnit, stock, config.currencyName);
	}

	private void clearAll(MinecraftServer server) {
		if (lastLine.isEmpty()) return;
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (lastLine.containsKey(player.getUUID())) ActionBar.sendPrice(player, "");
		}
		lastLine.clear();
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
}
