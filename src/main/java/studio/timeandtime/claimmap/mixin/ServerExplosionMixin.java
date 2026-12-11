package studio.timeandtime.claimmap.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import studio.timeandtime.claimmap.ClaimMap;
import studio.timeandtime.claimmap.RegionManager;

import java.util.ArrayList;
import java.util.List;

/**
 * Explosions damage entities normally, but inside a claimed cell they only destroy
 * blocks when the player the blast "concerns" has access to that cell (its owner or an
 * added member). The concerned player is, in order: the player who caused the blast (a
 * player, or the owner of a player-lit TNT), a creeper's current target, or — when
 * neither exists — the nearest player within {@value #CONCERN_RADIUS} blocks of the
 * blast centre. Blocks outside claims, and entity damage, are untouched.
 *
 * <p>The End dragon arena keeps its own rule: natural blocks survive any explosion and
 * only player-placed blocks break. Creeper blasts in claims follow
 * {@code creeperBreaksOwnClaim} (the claim of the player they chase).
 */
@Mixin(ServerExplosion.class)
public abstract class ServerExplosionMixin {
	@Shadow
	public abstract Entity getDirectSourceEntity();

	@Shadow
	public abstract LivingEntity getIndirectSourceEntity();

	@Shadow
	public abstract Vec3 center();

	@Shadow
	private ServerLevel level;

	/** How far from the blast a player still counts as the one it concerns. */
	private static final double CONCERN_RADIUS = 10.0;

	@ModifyVariable(method = "interactWithBlocks", at = @At("HEAD"), argsOnly = true)
	private List<BlockPos> filterClaimedBlocks(List<BlockPos> positions) {
		if (this.level == null || this.level.getServer() == null || positions == null || positions.isEmpty()) {
			return positions;
		}

		// Protect End dragon arena natural blocks from ANY explosion (crystals, beds, anchors, dragons)
		if (this.level.dimension() == Level.END) {
			studio.timeandtime.claimmap.world.EndArenaManager arena = ClaimMap.instance() != null ? ClaimMap.instance().endArena() : null;
			List<BlockPos> filtered = new ArrayList<>(positions.size());
			for (BlockPos pos : positions) {
				if (studio.timeandtime.claimmap.world.EndArenaManager.isMainIsland(this.level, pos)) {
					// Only allow destroying blocks if placed by player
					if (arena != null && arena.isPlayerPlaced(pos)) {
						filtered.add(pos);
					}
				} else {
					filtered.add(pos);
				}
			}
			return filtered;
		}

		ClaimMap map = ClaimMap.instance();
		if (map == null || !RegionManager.isClaimableWorld(this.level)) {
			return positions;
		}

		// A creeper's blast only reaches claim blocks when the config allows it.
		boolean creeperBlocked = getDirectSourceEntity() instanceof Creeper
				&& !map.config().creeperBreaksOwnClaim;
		ServerPlayer concerned = creeperBlocked ? null : concernedPlayer();

		RegionManager regions = map.regions();
		List<BlockPos> filtered = new ArrayList<>(positions.size());
		for (BlockPos pos : positions) {
			RegionManager.CellData cell = regions.get(regions.cellIdAt(this.level, pos.getX(), pos.getZ()));
			if (cell == null || (concerned != null && cell.hasAccess(concerned.getUUID().toString()))) {
				filtered.add(pos);
			}
		}
		return filtered;
	}

	/**
	 * The player this blast concerns: who caused it, else a creeper's target, else the
	 * nearest player within {@link #CONCERN_RADIUS} blocks of the blast centre (null if none).
	 */
	private ServerPlayer concernedPlayer() {
		LivingEntity indirect = getIndirectSourceEntity();
		if (indirect instanceof ServerPlayer player) {
			return player;
		}
		Entity direct = getDirectSourceEntity();
		if (direct instanceof ServerPlayer player) {
			return player;
		}
		if (direct instanceof Creeper creeper && creeper.getTarget() instanceof ServerPlayer player) {
			return player;
		}
		Vec3 center = center();
		if (center == null) {
			return null;
		}
		double best = CONCERN_RADIUS * CONCERN_RADIUS;
		ServerPlayer nearest = null;
		for (ServerPlayer player : this.level.players()) {
			double d = player.distanceToSqr(center);
			if (d <= best) {
				best = d;
				nearest = player;
			}
		}
		return nearest;
	}

	@Inject(method = "interactWithBlocks", at = @At("RETURN"))
	private void timesmp$revealAfterExplosion(List<BlockPos> positions, CallbackInfo ci) {
		if (this.level == null || positions == null || positions.isEmpty()) return;
		for (BlockPos pos : positions) {
			studio.timeandtime.claimmap.antixray.AntiXrayUpdater.revealAround(this.level, pos, 1);
		}
	}
}
