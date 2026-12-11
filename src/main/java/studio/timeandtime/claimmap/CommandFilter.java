package studio.timeandtime.claimmap;

import java.util.Locale;
import java.util.Set;

/**
 * Filter that determines which commands are visible and executable for regular players.
 * Regular players only see and can execute mod commands and whisper commands (/msg, /tell, /w).
 */
public final class CommandFilter {

	private CommandFilter() {}

	public static final Set<String> ALLOWED_MOD_COMMANDS = Set.of(
			"pay", "sell", "buy", "mail", "ah", "price", "order",
			"claim", "timesmp", "map", "help",
			"sethome", "delhome", "home", "d",
			"tpa", "tpaccept", "tpdeny", "tpacancel",
			"main", "sb", "wo", "skin"
	);

	public static final Set<String> ALLOWED_WHISPER_COMMANDS = Set.of(
			"msg", "tell", "w"
	);

	/**
	 * Commands that no player may run — not even an OP — because they leak or
	 * help recover the world seed (or other world internals). Denied before the
	 * admin bypass in {@code CommandsMixin#claimmap$gateCommands}.
	 */
	public static final Set<String> DENIED_COMMANDS = Set.of(
			"seed", "locate", "debug", "datapack"
	);

	/** True when {@code name} is on the hard-deny list (case-insensitive). */
	public static boolean isDenied(String name) {
		if (name == null || name.isBlank()) return false;
		return DENIED_COMMANDS.contains(name.toLowerCase(Locale.ROOT));
	}

	public static boolean isAllowedCommand(String name, ClaimMap mod) {
		if (name == null || name.isBlank()) return false;
		String lower = name.toLowerCase(Locale.ROOT);
		if (ALLOWED_WHISPER_COMMANDS.contains(lower) || ALLOWED_MOD_COMMANDS.contains(lower)) {
			return true;
		}
		// Dynamic world commands from WorldManager
		ClaimMap m = mod != null ? mod : ClaimMap.instance();
		if (m != null && m.worldManager() != null) {
			for (var info : m.worldManager().snapshot()) {
				if (info.name().equalsIgnoreCase(lower)) {
					return true;
				}
			}
		}
		return false;
	}
}
