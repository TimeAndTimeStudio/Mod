package studio.timeandtime.claimmap;

/**
 * Where a dead player comes back.
 *
 * <p>The server used to rewrite every respawn to the lobby, so a bed could never
 * be used and {@code /spawnpoint} did nothing on the main world. The order is
 * now the vanilla one, with the open-world fallback on top:
 *
 * <ol>
 *   <li><b>Bed</b> — a respawn point the player set and that still exists
 *       ({@code ServerPlayer#getRespawnConfig()}). The block itself is not read
 *       here; vanilla already refuses a broken bed and returns
 *       {@code missingRespawnBlock}, which lands in case 2.</li>
 *   <li><b>Random main-world spot</b> — no bed, or the bed is gone. A random
 *       spawn is the whole point of the open world: nobody is dropped on a
 *       fixed, camped coordinate.</li>
 *   <li><b>Lobby</b> — only when the brand has no main world at all (a
 *       lobby-only setup); kept so the existing lobby flow still works.</li>
 * </ol>
 *
 * <p>Pure decision logic, no Bukkit/Minecraft types, so it can be unit tested.
 */
public final class RespawnChoice {

	public enum Kind {
		/** The vanilla respawn config is usable: spawn at the bed. */
		BED,
		/** No bed: random safe position in the main world. */
		RANDOM_MAIN_WORLD,
		/** No main world at all: the lobby spawn. */
		LOBBY
	}

	private RespawnChoice() {
	}

	/**
	 * @param hasRespawnConfig the player has a respawn point (bed / spawnpoint)
	 * @param respawnBlockMissing vanilla flagged the bed as gone
	 *                         ({@code TeleportTransition#missingRespawnBlock()})
	 * @param hasMainWorld     an overworld exists to respawn into
	 */
	public static Kind decide(boolean hasRespawnConfig, boolean respawnBlockMissing, boolean hasMainWorld) {
		if (hasRespawnConfig && !respawnBlockMissing) return Kind.BED;
		if (hasMainWorld) return Kind.RANDOM_MAIN_WORLD;
		return Kind.LOBBY;
	}

	/** Whether the decision means the player stays out of the lobby. */
	public static boolean staysInMainWorld(Kind kind) {
		return kind != Kind.LOBBY;
	}
}
