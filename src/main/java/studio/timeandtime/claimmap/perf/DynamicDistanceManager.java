package studio.timeandtime.claimmap.perf;

import net.minecraft.server.MinecraftServer;
import studio.timeandtime.claimmap.ClaimMap;

/**
 * Dynamically adjusts server view-distance (5..10) and simulation-distance (3..5)
 * based on rolling MSPT so the server stays at a steady 20 TPS as player count grows.
 */
public final class DynamicDistanceManager {
	private static final int MIN_VIEW = 5;
	private static final int MAX_VIEW = 10;
	private static final int MIN_SIM = 3;
	private static final int MAX_SIM = 5;

	private int lastAdjustTick;

	public void tick(MinecraftServer server) {
		int tick = server.getTickCount();
		if (tick - lastAdjustTick < 200) return; // check every 10s
		lastAdjustTick = tick;

		int players = server.getPlayerList().getPlayerCount();
		if (players == 0) return;

		double mspt = server.getAverageTickTimeNanos() / 1_000_000.0;
		var list = server.getPlayerList();
		int curView = list.getViewDistance();
		int curSim = list.getSimulationDistance();

		if (mspt > 34.0) {
			if (curSim > MIN_SIM) {
				list.setSimulationDistance(curSim - 1);
				ClaimMap.LOGGER.info("[perf] MSPT={}ms -> lowered simulation-distance to {}",
						String.format("%.1f", mspt), curSim - 1);
			} else if (curView > MIN_VIEW) {
				list.setViewDistance(curView - 1);
				ClaimMap.LOGGER.info("[perf] MSPT={}ms -> lowered view-distance to {}",
						String.format("%.1f", mspt), curView - 1);
			}
		} else if (mspt < 22.0) {
			if (curView < MAX_VIEW) {
				list.setViewDistance(curView + 1);
				ClaimMap.LOGGER.info("[perf] MSPT={}ms -> raised view-distance to {}",
						String.format("%.1f", mspt), curView + 1);
			} else if (curSim < MAX_SIM) {
				list.setSimulationDistance(curSim + 1);
				ClaimMap.LOGGER.info("[perf] MSPT={}ms -> raised simulation-distance to {}",
						String.format("%.1f", mspt), curSim + 1);
			}
		}
	}
}
