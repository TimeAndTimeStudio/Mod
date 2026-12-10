package studio.timeandtime.claimmap.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Relative;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndPortalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.EndPlatformFeature;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import studio.timeandtime.claimmap.world.PortalReturn;
import studio.timeandtime.claimmap.world.PortalRouting;

import java.util.Set;

/**
 * Routes an End portal to the source world's own End dimension, and makes the
 * trip back land on the exact portal the player entered through.
 *
 * <ul>
 *   <li>{@code timesmp:<name>} → {@code timesmp:<name>_end}</li>
 *   <li>{@code timesmp:<name>_end} → the entry portal in {@code timesmp:<name>}</li>
 *   <li>main overworld / {@code minecraft:the_end} → vanilla (untouched, except
 *       the recording that lets the exit return to the entry portal)</li>
 * </ul>
 *
 * The arrival platform and transition mirror vanilla's
 * {@code EndPortalBlock#getPortalDestination}; only the destination level and
 * the exit target change. The custom End keeps its own dragon fight (the reused
 * End dimension type has {@code has_ender_dragon_fight}), which also creates
 * that world's exit portal after the dragon is defeated.
 */
@Mixin(EndPortalBlock.class)
public abstract class EndPortalBlockMixin {

	@Inject(method = "getPortalDestination(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/portal/TeleportTransition;",
			at = @At("HEAD"), cancellable = true)
	private void claimmap$perWorldEnd(ServerLevel level, Entity entity, BlockPos pos,
			CallbackInfoReturnable<TeleportTransition> cir) {
		ResourceKey<Level> source = level.dimension();
		ResourceKey<Level> destKey = PortalRouting.endDestination(source);
		MinecraftServer server = level.getServer();
		ServerPlayer player = entity instanceof ServerPlayer sp ? sp : null;

		if (destKey == null) {
			// Vanilla handles the main world's shared End. We still record the
			// entry so the exit can return the player to the portal they used.
			if (player == null) return;
			if (Level.END.equals(source)) {
				PortalReturn.Entry entry = PortalReturn.peek(player);
				if (entry != null && entry.originIs(Level.OVERWORLD) && entry.enteredIs(Level.END)) {
					PortalReturn.consume(player);
					cir.setReturnValue(returnTransition(server.overworld(), entry));
				}
			} else if (Level.OVERWORLD.equals(source)) {
				PortalReturn.record(player, Level.OVERWORLD, Level.END, pos,
						player.getYRot(), player.getXRot());
			}
			return;
		}

		ServerLevel dest = server.getLevel(destKey);
		if (dest == null) {
			cir.setReturnValue(null);
			return;
		}

		boolean fromCustomEnd = PortalRouting.isCustomEnd(source);
		Vec3 position;
		float yRot;
		float xRot;
		Set<Relative> relatives;

		if (!fromCustomEnd) {
			// Entering the world's own End: use the vanilla end spawn platform,
			// remembering the portal that sent the player here.
			if (player != null) {
				PortalReturn.record(player, source, destKey, pos, player.getYRot(), player.getXRot());
			}
			BlockPos spawn = ServerLevel.END_SPAWN_POINT;
			position = Vec3.atBottomCenterOf(spawn);
			EndPlatformFeature.createEndPlatform(dest, BlockPos.containing(position).below(), true);
			yRot = Direction.WEST.toYRot();
			xRot = 0.0f;
			relatives = Relative.union(Relative.DELTA, Set.of(Relative.X_ROT));
			if (entity instanceof ServerPlayer) {
				position = position.subtract(0.0, 1.0, 0.0);
			} else {
				position = Vec3.atBottomCenterOf(entity.adjustSpawnLocation(dest, spawn));
			}
			cir.setReturnValue(new TeleportTransition(dest, position, Vec3.ZERO, yRot, xRot, relatives,
					TeleportTransition.PLAY_PORTAL_SOUND.then(TeleportTransition.PLACE_PORTAL_TICKET)));
			return;
		}

		// Leaving the world's own End: return to the entry portal when we know it.
		if (player != null) {
			PortalReturn.Entry entry = PortalReturn.peek(player);
			if (entry != null && entry.originIs(destKey) && entry.enteredIs(source)) {
				PortalReturn.consume(player);
				cir.setReturnValue(returnTransition(dest, entry));
				return;
			}
		}

		// Fallback (no recorded trip): the world's spawn/respawn point.
		LevelData.RespawnData respawn = dest.getRespawnData();
		yRot = respawn.yaw();
		xRot = respawn.pitch();
		relatives = Relative.union(Relative.DELTA, Relative.ROTATION);
		if (entity instanceof ServerPlayer leaving) {
			// Prefer the player's own respawn point, but only when it is
			// inside this managed world. Without a bed the vanilla helper
			// would return the main overworld spawn, leaking the player
			// out of the world; in that case use the world spawn instead.
			ServerPlayer.RespawnConfig cfg = leaving.getRespawnConfig();
			ServerLevel respawnLevel = cfg == null ? null
					: server.getLevel(cfg.respawnData().dimension());
			if (respawnLevel != null && sameManagedWorld(respawnLevel, dest)) {
				TeleportTransition own = leaving.findRespawnPositionAndUseSpawnBlock(
						false, TeleportTransition.DO_NOTHING);
				if (own != null) {
					cir.setReturnValue(own);
					return;
				}
			}
		}
		position = Vec3.atBottomCenterOf(entity.adjustSpawnLocation(dest, respawn.pos()));
		cir.setReturnValue(new TeleportTransition(dest, position, Vec3.ZERO, yRot, xRot, relatives,
				TeleportTransition.PLAY_PORTAL_SOUND.then(TeleportTransition.PLACE_PORTAL_TICKET)));
	}

	/** The transition that puts a player back on the portal a recorded trip left from. */
	private static TeleportTransition returnTransition(ServerLevel dest, PortalReturn.Entry entry) {
		BlockPos safe = safeStand(dest, entry.pos());
		return new TeleportTransition(dest, Vec3.atBottomCenterOf(safe), Vec3.ZERO,
				entry.yaw(), entry.pitch(), Relative.union(Relative.DELTA, Relative.ROTATION),
				TeleportTransition.PLAY_PORTAL_SOUND.then(TeleportTransition.PLACE_PORTAL_TICKET));
	}

	/**
	 * The nearest safe spot to stand on near {@code around}: solid floor, room
	 * for the body, and never inside a portal block (which would bounce the
	 * player straight back). Searches the same level first, then the blocks
	 * above and below, falling back to one block up.
	 */
	private static BlockPos safeStand(ServerLevel level, BlockPos around) {
		for (int dy : new int[] {0, 1, -1, 2, -2}) {
			BlockPos best = null;
			double bestDist = Double.MAX_VALUE;
			for (int dx = -3; dx <= 3; dx++) {
				for (int dz = -3; dz <= 3; dz++) {
					BlockPos candidate = around.offset(dx, dy, dz);
					if (!canStand(level, candidate)) continue;
					double dist = dx * dx + dz * dz;
					if (dist < bestDist) {
						bestDist = dist;
						best = candidate;
					}
				}
			}
			if (best != null) return best;
		}
		return around.above();
	}

	private static boolean canStand(ServerLevel level, BlockPos pos) {
		BlockState at = level.getBlockState(pos);
		if (at.is(Blocks.END_PORTAL) || at.is(Blocks.NETHER_PORTAL)) return false;
		if (!at.getCollisionShape(level, pos).isEmpty()) return false;
		BlockPos above = pos.above();
		if (!level.getBlockState(above).getCollisionShape(level, above).isEmpty()) return false;
		return level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP);
	}

	/** Whether {@code candidate} is the same managed world as {@code world}. */
	private static boolean sameManagedWorld(ServerLevel candidate, ServerLevel world) {
		if (candidate == null) return false;
		if (candidate == world) return true;
		String a = PortalRouting.worldName(candidate.dimension());
		String b = PortalRouting.worldName(world.dimension());
		return a != null && a.equals(b);
	}
}
