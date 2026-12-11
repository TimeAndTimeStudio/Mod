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
 * Explosions damage entities normally and destroy blocks freely outside claims.
 * Inside a claimed cell, blocks are destroyed only when the blast "concerns" a
 * player with access to that cell (its owner or an added member):
 *
 * <ul>
 *   <li>If the blast has an involved player — the player who caused it (a player,
 *       or the owner of a player-lit TNT) or a creeper's current target — that
 *       player alone decides: blocks break exactly in the cells they can access.</li>
 *   <li>If there is no involved player, any owner or added member standing within
 *       {@value #CONCERN_RADIUS} blocks of the blast centre lets the cells they
 *       can access break.</li>
 * </ul>
 *
 * <p>Blocks outside claims and entity damage are untouched. The End dragon arena
 * keeps its own rule: natural blocks survive any explosion and only player-placed
 * blocks break. A creeper blast never breaks claim blocks at all when
 * {@code creeperBreaksOwnClaim} is disabled.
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

	/** How far from the blast an owner/member still counts for the fallback check. */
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

		// A creeper's blast never reaches claim blocks when the config disables it.
		if (getDirectSourceEntity() instanceof Creeper && !map.config().creeperBreaksOwnClaim) {
			return withoutClaimed(positions, map);
		}

		// Who the blast concerns: a single involved player if any, otherwise every
		// owner/member near the blast centre (checked per cell below).
		ServerPlayer involved = involvedPlayer();
		List<ServerPlayer> nearby = involved == null ? playersWithin(CONCERN_RADIUS) : List.of();

		RegionManager regions = map.regions();
		List<BlockPos> filtered = new ArrayList<>(positions.size());
		for (BlockPos pos : positions) {
			RegionManager.CellData cell = regions.get(regions.cellIdAt(this.level, pos.getX(), pos.getZ()));
			if (cell == null || mayBreak(cell, involved, nearby)) {
				filtered.add(pos);
			}
		}
		return filtered;
	}

	/** Whether an explosion may break blocks of {@code cell}, given the involved/nearby players. */
	private boolean mayBreak(RegionManager.CellData cell, ServerPlayer involved, List<ServerPlayer> nearby) {
		if (involved != null) {
			return cell.hasAccess(involved.getUUID().toString());
		}
		for (ServerPlayer player : nearby) {
			if (cell.hasAccess(player.getUUID().toString())) {
				return true;
			}
		}
		return false;
	}

	/** Every position that is not inside a claimed cell (used when claims are fully protected). */
	private List<BlockPos> withoutClaimed(List<BlockPos> positions, ClaimMap map) {
		RegionManager regions = map.regions();
		List<BlockPos> kept = new ArrayList<>(positions.size());
		for (BlockPos pos : positions) {
			if (regions.get(regions.cellIdAt(this.level, pos.getX(), pos.getZ())) == null) {
				kept.add(pos);
			}
		}
		return kept;
	}

	/**
	 * The player this blast concerns, or null: who caused it (a player, or a creeper's
	 * current player target).
	 */
	private ServerPlayer involvedPlayer() {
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
		return null;
	}

	/** Players within {@code radius} blocks of the blast centre. */
	private List<ServerPlayer> playersWithin(double radius) {
		List<ServerPlayer> out = new ArrayList<>();
		Vec3 center = center();
		if (center == null) {
			return out;
		}
		double r2 = radius * radius;
		for (ServerPlayer player : this.level.players()) {
			if (player.distanceToSqr(center) <= r2) {
				out.add(player);
			}
		}
		return out;
	}

	@Inject(method = "interactWithBlocks", at = @At("RETURN"))
	private void timesmp$revealAfterExplosion(List<BlockPos> positions, CallbackInfo ci) {
		if (this.level == null || positions == null || positions.isEmpty()) return;
		for (BlockPos pos : positions) {
			studio.timeandtime.claimmap.antixray.AntiXrayUpdater.revealAround(this.level, pos, 1);
		}
	}
}
