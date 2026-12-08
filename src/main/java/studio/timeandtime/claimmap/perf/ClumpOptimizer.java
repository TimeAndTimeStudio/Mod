package studio.timeandtime.claimmap.perf;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.phys.AABB;

import java.util.List;

/**
 * Native XP orb clumping (replaces the standalone Clumps mod): merges nearby
 * XP orbs around players into fewer entities to reduce tick overhead.
 */
public final class ClumpOptimizer {
	private static final double MERGE_RADIUS_SQ = 2.5 * 2.5;

	public void tick(MinecraftServer server) {
		if (server.getTickCount() % 20 != 0) return;
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			ServerLevel level = player.level();
			AABB area = player.getBoundingBox().inflate(24.0);
			List<ExperienceOrb> orbs = level.getEntitiesOfClass(ExperienceOrb.class, area,
					o -> o.isAlive() && !o.isRemoved());
			if (orbs.size() < 2) continue;

			for (int i = 0; i < orbs.size(); i++) {
				ExperienceOrb primary = orbs.get(i);
				if (!primary.isAlive() || primary.isRemoved()) continue;
				int totalXp = primary.getValue();
				boolean merged = false;
				for (int j = i + 1; j < orbs.size(); j++) {
					ExperienceOrb other = orbs.get(j);
					if (!other.isAlive() || other.isRemoved()) continue;
					if (primary.distanceToSqr(other) <= MERGE_RADIUS_SQ) {
						totalXp += other.getValue();
						other.discard();
						merged = true;
					}
				}
				if (merged) {
					ExperienceOrb combined = new ExperienceOrb(level, primary.getX(), primary.getY(), primary.getZ(), totalXp);
					primary.discard();
					level.addFreshEntity(combined);
				}
			}
		}
	}
}
