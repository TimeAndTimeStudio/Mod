package studio.timeandtime.claimmap.antixray;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import studio.timeandtime.claimmap.ClaimMap;

/**
 * Forces real block updates to tracking players whenever a block is broken,
 * attacked, or exploded so hidden/faked ores immediately reveal their true state.
 */
public final class AntiXrayUpdater {
	private AntiXrayUpdater() {
	}

	public static void revealAround(ServerLevel level, BlockPos center, int radius) {
		if (level == null || center == null || radius < 1) return;
		var cfg = ClaimMap.activeConfig();
		if (cfg == null || !cfg.antiXrayEnabled || cfg.antiXrayMode <= 0) return;
		int r = Math.min(3, radius);
		BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
		var chunkSource = level.getChunkSource();
		for (int dx = -r; dx <= r; dx++) {
			for (int dy = -r; dy <= r; dy++) {
				for (int dz = -r; dz <= r; dz++) {
					if (dx == 0 && dy == 0 && dz == 0) continue;
					if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) > r) continue;
					cursor.set(center.getX() + dx, center.getY() + dy, center.getZ() + dz);
					chunkSource.blockChanged(cursor);
				}
			}
		}
	}
}
