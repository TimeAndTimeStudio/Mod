package studio.timeandtime.claimmap.world;

import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;

/**
 * One place that turns a level into the short names used across the mod
 * (tab list, status dashboard, logs).
 */
public final class WorldLabels {
	private WorldLabels() {
	}

	/** Short label: {@code lobby}, {@code main}, or the dimension path. */
	public static String label(Level level) {
		if (level == null) return "unknown";
		if (WorldManager.isLobby(level)) return "lobby";
		Identifier id = level.dimension().identifier();
		if (id.getNamespace().equals("minecraft") && id.getPath().equals("overworld")) return "main";
		return id.getPath();
	}

	/** Full dimension id, for example {@code timesmp:lobby}. */
	public static String id(Level level) {
		return level == null ? "unknown" : level.dimension().identifier().toString();
	}
}