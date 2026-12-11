package studio.timeandtime.claimmap.status;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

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
		server.addProperty("viewDistance", info.viewDistance());
		server.addProperty("simulationDistance", info.simulationDistance());
		server.addProperty("paused", info.paused());
		root.add("server", server);

		StatusSnapshot.HostInfo h = s.host();
		if (h != null) {
			JsonObject host = new JsonObject();
			host.addProperty("cpuModel", h.cpuModel());
			host.addProperty("cores", h.cores());
			host.addProperty("os", h.os());
			host.addProperty("javaVersion", h.javaVersion());
			host.addProperty("systemCpuPercent", h.systemCpuPercent());
			host.addProperty("load1", h.load1());
			host.addProperty("load5", h.load5());
			host.addProperty("load15", h.load15());
			host.addProperty("cpuTempC", h.cpuTempC());
			host.addProperty("ramUsedMb", h.ramUsedMb());
			host.addProperty("ramTotalMb", h.ramTotalMb());
			host.addProperty("diskUsedGb", h.diskUsedGb());
			host.addProperty("diskTotalGb", h.diskTotalGb());
			host.addProperty("hostUptimeSec", h.hostUptimeSec());
			root.add("host", host);
		}

		StatusSnapshot.PowerInfo pw = s.power();
		if (pw != null) {
			JsonObject power = new JsonObject();
			power.addProperty("watts", pw.watts());
			power.addProperty("cpuWatts", pw.cpuWatts());
			power.addProperty("platformWatts", pw.platformWatts());
			power.addProperty("psuEfficiency", pw.psuEfficiency());
			power.addProperty("level", pw.level());
			power.addProperty("pricePerKwh", pw.pricePerKwh());
			power.addProperty("currency", pw.currency());
			root.add("power", power);
		}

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
			o.addProperty("saturation", p.saturation());
			o.addProperty("xpLevel", p.xpLevel());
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

	/** {@code /api/power}: current estimate plus accumulated and projected energy cost. */
	public static String power(StatusSnapshot s, EnergyMeter energy) {
		JsonObject root = new JsonObject();
		if (s == null || s.power() == null) return root.toString();
		StatusSnapshot.PowerInfo p = s.power();
		double price = p.pricePerKwh();
		double watts = p.watts();

		root.addProperty("watts", watts);
		root.addProperty("cpuWatts", p.cpuWatts());
		root.addProperty("platformWatts", p.platformWatts());
		root.addProperty("psuEfficiency", p.psuEfficiency());
		root.addProperty("level", p.level());
		root.addProperty("pricePerKwh", price);
		root.addProperty("currency", p.currency());

		double dayKwh = energy == null ? 0 : energy.dayKwh();
		double monthKwh = energy == null ? 0 : energy.monthKwh();
		root.addProperty("dayKwh", round2(dayKwh));
		root.addProperty("dayCost", round2(dayKwh * price));
		root.addProperty("monthKwh", round2(monthKwh));
		root.addProperty("monthCost", round2(monthKwh * price));
		root.addProperty("trackedSince", energy == null ? 0 : energy.startMs());
		if (energy != null) {
			root.add("history", JsonParser.parseString(energy.historyJson()).getAsJsonArray());
		}

		double projectedDayKwh = watts * 24.0 / 1000.0;
		double projectedMonthKwh = projectedDayKwh * 30.0;
		root.addProperty("projectedDayKwh", round2(projectedDayKwh));
		root.addProperty("projectedDayCost", round2(projectedDayKwh * price));
		root.addProperty("projectedMonthKwh", round2(projectedMonthKwh));
		root.addProperty("projectedMonthCost", round2(projectedMonthKwh * price));
		return root.toString();
	}

	private static double round2(double v) {
		return Math.round(v * 100.0) / 100.0;
	}
}