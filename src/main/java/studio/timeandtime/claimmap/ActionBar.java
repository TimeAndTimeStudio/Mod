package studio.timeandtime.claimmap;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sends short transient messages to the player's action bar (the overlay
 * text above the hotbar) instead of chat, so they don't clutter the chat log.
 *
 * <p>{@link #send} also marks the player as "busy" for a moment so the
 * periodic held-item price ticker knows to stay quiet while a countdown or an
 * announcement owns the bar. {@link #sendPrice} never marks: price lines are
 * rewritten every second anyway and must not block anything else.
 */
public final class ActionBar {
	/** How long after a normal overlay the price ticker keeps its hands off. */
	private static final long BUSY_MS = 3_000L;
	/** UUID -> last time a non-price overlay was shown. */
	private static final ConcurrentHashMap<UUID, Long> LAST_OTHER = new ConcurrentHashMap<>();

	private ActionBar() {
	}

	public static void send(ServerPlayer player, String text) {
		if (player == null || !player.isAlive()) return;
		LAST_OTHER.put(player.getUUID(), System.currentTimeMillis());
		player.sendOverlayMessage(Component.literal(text));
	}

	/** Price line: replaces the overlay without claiming it from other senders. */
	public static void sendPrice(ServerPlayer player, String text) {
		if (player == null || !player.isAlive()) return;
		player.sendOverlayMessage(Component.literal(text));
	}

	/** True while another overlay (teleport countdown, zone, protection...) owns the bar. */
	public static boolean busy(UUID uuid) {
		Long at = LAST_OTHER.get(uuid);
		return at != null && System.currentTimeMillis() - at < BUSY_MS;
	}

	/** Drops the busy marks of players that are no longer online. */
	public static void prune(Set<UUID> online) {
		LAST_OTHER.keySet().removeIf(uuid -> !online.contains(uuid));
	}
}
