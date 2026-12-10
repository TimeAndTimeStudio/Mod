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
import net.minecraft.world.level.block.EndPortalBlock;
import net.minecraft.world.level.levelgen.feature.EndPlatformFeature;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import studio.timeandtime.claimmap.world.PortalRouting;

import java.util.Set;

/**
 * Routes an End portal to the source world's own End dimension.
 *
 * <ul>
 *   <li>{@code timesmp:<name>} → {@code timesmp:<name>_end}</li>
 *   <li>{@code timesmp:<name>_end} → {@code timesmp:<name>} spawn</li>
 *   <li>main overworld / {@code minecraft:the_end} → vanilla (untouched)</li>
 * </ul>
 *
 * The arrival platform and transition mirror vanilla's
 * {@code EndPortalBlock#getPortalDestination}; only the destination level
 * changes. The custom End keeps its own dragon fight (the reused End dimension
 * type has {@code has_ender_dragon_fight}), which also creates that world's
 * exit portal after the dragon is defeated.
 */
@Mixin(EndPortalBlock.class)
public abstract class EndPortalBlockMixin {

	@Inject(method = "getPortalDestination(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/portal/TeleportTransition;",
			at = @At("HEAD"), cancellable = true)
	private void claimmap$perWorldEnd(ServerLevel level, Entity entity, BlockPos pos,
			CallbackInfoReturnable<TeleportTransition> cir) {
		ResourceKey<Level> destKey = PortalRouting.endDestination(level.dimension());
		if (destKey == null) return; // vanilla handles the main world
		MinecraftServer server = level.getServer();
		ServerLevel dest = server.getLevel(destKey);
		if (dest == null) {
			cir.setReturnValue(null);
			return;
		}

		boolean fromCustomEnd = PortalRouting.isCustomEnd(level.dimension());
		Vec3 position;
		float yRot;
		float xRot;
		Set<Relative> relatives;

		if (!fromCustomEnd) {
			// Entering the world's own End: use the vanilla end spawn platform.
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
		} else {
			// Leaving the world's own End: return to the world's spawn.
			LevelData.RespawnData respawn = dest.getRespawnData();
			yRot = respawn.yaw();
			xRot = respawn.pitch();
			relatives = Relative.union(Relative.DELTA, Relative.ROTATION);
			if (entity instanceof ServerPlayer player) {
				// Prefer the player's own respawn point, but only when it is
				// inside this managed world. Without a bed the vanilla helper
				// would return the main overworld spawn, leaking the player
				// out of the world; in that case use the world spawn instead.
				ServerPlayer.RespawnConfig cfg = player.getRespawnConfig();
				ServerLevel respawnLevel = cfg == null ? null
						: server.getLevel(cfg.respawnData().dimension());
				if (respawnLevel != null && sameManagedWorld(respawnLevel, dest)) {
					TeleportTransition own = player.findRespawnPositionAndUseSpawnBlock(
							false, TeleportTransition.DO_NOTHING);
					if (own != null) {
						cir.setReturnValue(own);
						return;
					}
				}
			}
			position = Vec3.atBottomCenterOf(entity.adjustSpawnLocation(dest, respawn.pos()));
		}

		cir.setReturnValue(new TeleportTransition(dest, position, Vec3.ZERO, yRot, xRot, relatives,
				TeleportTransition.PLAY_PORTAL_SOUND.then(TeleportTransition.PLACE_PORTAL_TICKET)));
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
