package studio.timeandtime.claimmap.status;

import java.util.List;

/**
 * Immutable one-second view of the server, safe to read from the HTTP thread.
 * Player coordinates are deliberately absent: the dashboard only reports the
 * world, the claim area and the biome.
 */
public record StatusSnapshot(
		long ts,
		ServerInfo server,
		HostInfo host,
		PowerInfo power,
		List<ThreadLoad> threads,
		List<ProcessUsage> processes,
		List<WorldUsage> worlds,
		List<PlayerInfo> players
) {
	public record ServerInfo(
			long uptimeSec,
			double tps,
			double mspt,
			double msptP95,
			int playersOnline,
			long heapUsedMb,
			long heapCommittedMb,
			long heapMaxMb,
			long nonHeapMb,
			long rssMb,
			double cpuPercent,
			long gcCount,
			long gcTimeMs,
			/** Current server view-distance (chunk radius sent to clients). */
			int viewDistance,
			/** Current server simulation-distance (chunk radius ticked). */
			int simulationDistance,
			/** True while the server tick is paused because it has no players. */
			boolean paused
	) {
	}

	/** Physical machine details, measured from /proc and /sys (Linux). */
	public record HostInfo(
			String cpuModel,
			int cores,
			String os,
			String javaVersion,
			double systemCpuPercent,
			double load1,
			double load5,
			double load15,
			double cpuTempC,
			long ramUsedMb,
			long ramTotalMb,
			double diskUsedGb,
			double diskTotalGb,
			long hostUptimeSec
	) {
	}

	/** Estimated wall power and load level (no readable wall meter on this host). */
	public record PowerInfo(
			double watts,
			double cpuWatts,
			double platformWatts,
			double psuEfficiency,
			String level,
			double pricePerKwh,
			String currency
	) {
	}

	public record ThreadLoad(String group, double cpuPercent, String state) {
	}

	public record ProcessUsage(long pid, String name, double cpuPercent, long rssMb) {
	}

	public record WorldUsage(
			String id,
			String label,
			int players,
			double mspt,
			double msptP95,
			int chunks,
			int entities
	) {
	}

	public record AreaInfo(String id, String owner, int members) {
	}

	public record ActionInfo(String type, String detail, long agoSec) {
	}

	public record PlayerInfo(
			String name,
			String world,
			String worldId,
			AreaInfo area,
			String biome,
			double health,
			int food,
			double saturation,
			int xpLevel,
			int pingMs,
			String gameMode,
			long onlineSec,
			long afkSec,
			String doing,
			ActionInfo lastAction,
			List<ActionInfo> recent
	) {
	}
}