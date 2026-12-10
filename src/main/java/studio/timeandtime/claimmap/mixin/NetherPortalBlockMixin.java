package studio.timeandtime.claimmap.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import studio.timeandtime.claimmap.world.PortalReturn;
import studio.timeandtime.claimmap.world.PortalRouting;

/**
 * Routes a Nether portal to the source world's own Nether dimension, and makes
 * the trip back land on the exact portal the player entered through.
 *
 * <ul>
 *   <li>{@code timesmp:<name>} → {@code timesmp:<name>_nether}</li>
 *   <li>{@code timesmp:<name>_nether} → {@code timesmp:<name>}</li>
 *   <li>main overworld / {@code minecraft:the_nether} → vanilla (untouched,
 *       except the recording that lets the exit return to the entry portal)</li>
 * </ul>
 *
 * The vanilla exit-portal search/creation is reused through
 * {@link NetherPortalBlockInvoker}; when a matching {@link PortalReturn} entry
 * exists the search is aimed at the recorded portal instead of the scaled
 * coordinates, so both managed worlds and the main world return the player to
 * where they left.
 */
@Mixin(NetherPortalBlock.class)
public abstract class NetherPortalBlockMixin {

	@Inject(method = "getPortalDestination(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/portal/TeleportTransition;",
			at = @At("HEAD"), cancellable = true)
	private void claimmap$perWorldNether(ServerLevel level, Entity entity, BlockPos pos,
			CallbackInfoReturnable<TeleportTransition> cir) {
		ResourceKey<Level> source = level.dimension();
		ResourceKey<Level> destKey = PortalRouting.netherDestination(source);
		MinecraftServer server = level.getServer();
		ServerPlayer player = entity instanceof ServerPlayer sp ? sp : null;

		if (destKey == null) {
			// Vanilla handles the main world's shared Nether. We still record the
			// entry so the exit can return the player to the portal they used.
			if (player == null) return;
			if (PortalRouting.isNetherDimension(source)) {
				returnViaRecordedPortal(entity, player, pos, Level.OVERWORLD, Level.NETHER,
						server.overworld(), cir);
			} else if (Level.OVERWORLD.equals(source)) {
				PortalReturn.record(player, Level.OVERWORLD, Level.NETHER, pos,
						player.getYRot(), player.getXRot());
			}
			return;
		}

		ServerLevel dest = server.getLevel(destKey);
		if (dest == null) {
			// The world has no Nether dimension loaded: never teleport.
			cir.setReturnValue(null);
			return;
		}

		if (player != null) {
			if (PortalRouting.isNetherDimension(source)) {
				if (returnViaRecordedPortal(entity, player, pos, destKey, source, dest, cir)) {
					return;
				}
			} else {
				PortalReturn.record(player, source, destKey, pos, player.getYRot(), player.getXRot());
			}
		}

		// Default behaviour: search/create the exit portal near the scaled coordinates.
		WorldBorder border = dest.getWorldBorder();
		double scale = DimensionType.getTeleportationScale(level.dimensionType(), dest.dimensionType());
		BlockPos clamped = border.clampToBounds(
				entity.getX() * scale, entity.getY(), entity.getZ() * scale);
		TeleportTransition transition = ((NetherPortalBlockInvoker) (Object) this)
				.claimmap$getExitPortal(dest, entity, pos, clamped,
						PortalRouting.isNetherDimension(dest.dimension()), border);
		cir.setReturnValue(transition);
	}

	/**
	 * When the player has a recorded trip back to {@code originKey}, teleports
	 * them onto that portal (reusing vanilla's exit-portal placement so they
	 * stand safely beside it) and returns {@code true}. Otherwise records
	 * nothing and returns {@code false} so the caller falls back to vanilla.
	 */
	private boolean returnViaRecordedPortal(Entity entity, ServerPlayer player, BlockPos pos,
			ResourceKey<Level> originKey, ResourceKey<Level> enteredKey, ServerLevel dest,
			CallbackInfoReturnable<TeleportTransition> cir) {
		PortalReturn.Entry entry = PortalReturn.peek(player);
		if (entry == null || dest == null
				|| !entry.originIs(originKey) || !entry.enteredIs(enteredKey)) {
			return false;
		}
		BlockPos origin = entry.pos();
		WorldBorder border = dest.getWorldBorder();
		BlockPos clamped = border.clampToBounds(origin.getX(), origin.getY(), origin.getZ());
		TeleportTransition transition = ((NetherPortalBlockInvoker) (Object) this)
				.claimmap$getExitPortal(dest, entity, pos, clamped,
						PortalRouting.isNetherDimension(dest.dimension()), border);
		if (transition == null) return false;
		PortalReturn.consume(player);
		cir.setReturnValue(transition);
		return true;
	}
}
