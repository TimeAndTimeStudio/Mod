package studio.timeandtime.claimmap.status;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

import java.util.List;

/** Renders a snapshot as the JSON the page consumes. */
public final class StatusJson {
	private StatusJson() {
	}

	public static String status(StatusSnapshot s) {
		JsonObject root = new JsonObject();
		root.addProperty("ts", s.ts());

		StatusSnapshot.ServerInfo info = s.server();
		JsonObject server = new JsonObject();
		server.addProperty("uptimeSec", info.uptimeSec());
		server.addProperty("tps", info.tps());
		server.addProperty("mspt", info.mspt());
		server.addProperty("msptP95", info.msptP95());
		server.addProperty("playersOnline", info.playersOnline());
		server.addProperty("heapUsedMb", info.heapUsedMb());
		server.addProperty("heapCommittedMb", info.heapCommittedMb());
		server.addProperty("heapMaxMb", info.heapMaxMb());
		server.addProperty("nonHeapMb", info.nonHeapMb());
		server.addProperty("rssMb", info.rssMb());
		server.addProperty("cpuPercent", info.cpuPercent());
		server.addProperty("gcCount", info.gcCount());
		server.addProperty("gcTimeMs", info.gcTimeMs());
		root.add("server", server);

		JsonArray threads = new JsonArray();
		for (StatusSnapshot.ThreadLoad t : s.threads()) {
			JsonObject o = new JsonObject();
			o.addProperty("group", t.group());
			o.addProperty("cpuPercent", t.cpuPercent());
			o.addProperty("state", t.state());
			threads.add(o);
		}
		root.add("threads", threads);

		JsonArray processes = new JsonArray();
		for (StatusSnapshot.ProcessUsage p : s.processes()) {
			JsonObject o = new JsonObject();
			o.addProperty("pid", p.pid());
			o.addProperty("name", p.name());
			o.addProperty("cpuPercent", p.cpuPercent());
			o.addProperty("rssMb", p.rssMb());
			processes.add(o);
		}
		root.add("processes", processes);

		JsonArray worlds = new JsonArray();
		for (StatusSnapshot.WorldUsage w : s.worlds()) {
			JsonObject o = new JsonObject();
			o.addProperty("id", w.id());
			o.addProperty("label", w.label());
			o.addProperty("players", w.players());
			o.addProperty("mspt", w.mspt());
			o.addProperty("msptP95", w.msptP95());
			o.addProperty("chunks", w.chunks());
			o.addProperty("entities", w.entities());
			worlds.add(o);
		}
		root.add("worlds", worlds);

		JsonArray players = new JsonArray();
		for (StatusSnapshot.PlayerInfo p : s.players()) {
			JsonObject o = new JsonObject();
			o.addProperty("name", p.name());
			o.addProperty("world", p.world());
			o.addProperty("worldId", p.worldId());
			if (p.area() == null) {
				o.add("area", JsonNull.INSTANCE);
			} else {
				JsonObject area = new JsonObject();
				area.addProperty("id", p.area().id());
				area.addProperty("owner", p.area().owner() == null ? "" : p.area().owner());
				area.addProperty("members", p.area().members());
				o.add("area", area);
			}
			o.addProperty("biome", p.biome());
			o.addProperty("health", p.health());
			o.addProperty("food", p.food());
			o.addProperty("pingMs", p.pingMs());
			o.addProperty("gameMode", p.gameMode());
			o.addProperty("onlineSec", p.onlineSec());
			o.addProperty("afkSec", p.afkSec());
			o.addProperty("doing", p.doing());
			o.add("lastAction", action(p.lastAction()));
			JsonArray recent = new JsonArray();
			List<StatusSnapshot.ActionInfo> list = p.recent();
			if (list != null) {
				for (StatusSnapshot.ActionInfo a : list) recent.add(action(a));
			}
			o.add("recent", recent);
			players.add(o);
		}
		root.add("players", players);

		return root.toString();
	}

	private static com.google.gson.JsonElement action(StatusSnapshot.ActionInfo a) {
		if (a == null) return JsonNull.INSTANCE;
		JsonObject o = new JsonObject();
		o.addProperty("type", a.type());
		o.addProperty("detail", a.detail());
		o.addProperty("agoSec", a.agoSec());
		return o;
	}
}