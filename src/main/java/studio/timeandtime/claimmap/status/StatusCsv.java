package studio.timeandtime.claimmap.status;

/**
 * CSV exports for the live snapshot. Values are RFC 4180 quoted only when
 * needed, so the files open cleanly in Excel, Numbers and LibreOffice.
 */
public final class StatusCsv {
	private StatusCsv() {
	}

	/** Players currently online, including area/biome but never coordinates. */
	public static String players(StatusSnapshot snapshot) {
		StringBuilder sb = new StringBuilder(512);
		sb.append("name,world,world_id,area,claim_owner,claim_members,biome,health,food,saturation,xp_level,ping_ms,")
				.append("game_mode,online_sec,afk_sec,doing,last_action_type,last_action_detail,last_action_ago_sec\r\n");
		if (snapshot == null) return sb.toString();

		for (StatusSnapshot.PlayerInfo p : snapshot.players()) {
			StatusSnapshot.AreaInfo area = p.area();
			sb.append(quote(p.name())).append(',')
					.append(quote(p.world())).append(',')
					.append(quote(p.worldId())).append(',')
					.append(quote(area == null ? "" : area.id())).append(',')
					.append(quote(area == null || area.owner() == null ? "" : area.owner())).append(',')
					.append(area == null ? 0 : area.members()).append(',')
					.append(quote(p.biome())).append(',')
					.append(p.health()).append(',')
					.append(p.food()).append(',')
					.append(p.saturation()).append(',')
					.append(p.xpLevel()).append(',')
					.append(p.pingMs()).append(',')
					.append(quote(p.gameMode())).append(',')
					.append(p.onlineSec()).append(',')
					.append(p.afkSec()).append(',')
					.append(quote(p.doing()));

			StatusSnapshot.ActionInfo last = p.lastAction();
			sb.append(',').append(quote(last == null ? "" : last.type()))
					.append(',').append(quote(last == null ? "" : last.detail()))
					.append(',').append(last == null ? 0 : last.agoSec())
					.append("\r\n");
		}
		return sb.toString();
	}

	/** Per-world summary of the current snapshot. */
	public static String worlds(StatusSnapshot snapshot) {
		StringBuilder sb = new StringBuilder(256);
		sb.append("id,label,players,mspt,mspt_p95,chunks,entities\r\n");
		if (snapshot == null) return sb.toString();

		for (StatusSnapshot.WorldUsage w : snapshot.worlds()) {
			sb.append(quote(w.id())).append(',')
					.append(quote(w.label())).append(',')
					.append(w.players()).append(',')
					.append(w.mspt()).append(',')
					.append(w.msptP95()).append(',')
					.append(w.chunks()).append(',')
					.append(w.entities()).append("\r\n");
		}
		return sb.toString();
	}

	private static String quote(String value) {
		if (value == null || value.isEmpty()) return "";
		boolean needs = false;
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			if (c == ',' || c == '"' || c == '\n' || c == '\r') {
				needs = true;
				break;
			}
		}
		if (!needs) return value;
		return '"' + value.replace("\"", "\"\"") + '"';
	}
}