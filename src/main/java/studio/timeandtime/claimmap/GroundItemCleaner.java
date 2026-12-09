package studio.timeandtime.claimmap;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Periodically removes dropped {@link ItemEntity}s from every loaded world.
 *
 * <p>Only item entities are touched: player inventories, containers, mail,
 * markets and auctions are never scanned. Experience orbs are intentionally
 * left alone. Items with custom names are cleared too.
 *
 * <p>Warnings are sent through the action bar at the configured number of
 * seconds before each sweep. The first sweep happens one full interval after
 * the server starts.
 */
public final class GroundItemCleaner {
	private final ClaimMapConfig cfg;
	private final Set<Integer> warned = new HashSet<>();
	private String cachedWarningSpec;
	private int[] cachedWarnings = new int[0];

	private static volatile long lastSecondsLeft = -1L;

	public static long secondsLeft() {
		return lastSecondsLeft;
	}

	public GroundItemCleaner(ClaimMapConfig cfg) {
		this.cfg = cfg;
	}

	public void tick(MinecraftServer server) {
		if (server == null || !cfg.itemClearEnabled || cfg.itemClearSeconds <= 0) return;

		long intervalTicks = cfg.itemClearSeconds * 20L;
		long tick = server.getTickCount();
		long remainder = tick % intervalTicks;

		if (remainder == 0L && tick > 0L) {
			clear(server);
			warned.clear();
			return;
		}

		// Remaining seconds rounded up, so a warning fires once when the
		// countdown reaches (or just passes) its threshold.
		long secondsLeft = (intervalTicks - remainder + 19L) / 20L;
		lastSecondsLeft = secondsLeft;
		for (int warning : warnings()) {
			if (warning > 0 && secondsLeft <= warning && warned.add(warning)) {
				String message = String.format(cfg.itemClearMessage, warning);
				for (ServerPlayer player : server.getPlayerList().getPlayers()) {
					ActionBar.send(player, message);
				}
			}
		}
	}

	private void clear(MinecraftServer server) {
		List<ItemEntity> items = new ArrayList<>();
		int worlds = 0;
		for (ServerLevel level : server.getAllLevels()) {
			worlds++;
			for (Entity entity : level.getAllEntities()) {
				if (entity instanceof ItemEntity item && item.isAlive() && !item.isRemoved()) {
					items.add(item);
				}
			}
		}
		for (ItemEntity item : items) {
			item.discard();
		}

		int count = items.size();
		if (count > 0) {
			ClaimMap.LOGGER.info("[timesmp] Cleared {} dropped items across {} worlds", count, worlds);
			Component message = Component.literal("§c[ล้างไอเท็ม] ล้างไอเท็มบนพื้นแล้ว " + count + " ชิ้น");
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				player.sendSystemMessage(message);
			}
		} else {
			ClaimMap.LOGGER.debug("[timesmp] Item clear found no dropped items across {} worlds", worlds);
		}
	}

	private int[] warnings() {
		String spec = cfg.itemClearWarnings == null ? "" : cfg.itemClearWarnings.trim();
		if (spec.equals(cachedWarningSpec)) return cachedWarnings;
		cachedWarningSpec = spec;
		if (spec.isEmpty()) {
			cachedWarnings = new int[0];
			return cachedWarnings;
		}
		List<Integer> out = new ArrayList<>();
		for (String part : spec.split(",")) {
			try {
				int value = Integer.parseInt(part.trim());
				if (value > 0) out.add(value);
			} catch (NumberFormatException ignored) {
				// Ignore malformed warnings rather than failing the whole sweep.
			}
		}
		cachedWarnings = out.stream().mapToInt(Integer::intValue).toArray();
		return cachedWarnings;
	}
}
