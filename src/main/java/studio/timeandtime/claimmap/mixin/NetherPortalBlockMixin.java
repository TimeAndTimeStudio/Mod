package studio.timeandtime.claimmap.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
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
import studio.timeandtime.claimmap.world.PortalRouting;

/**
 * Routes a Nether portal to the source world's own Nether dimension.
 *
 * <ul>
 *   <li>{@code timesmp:<name>} → {@code timesmp:<name>_nether}</li>
 *   <li>{@code timesmp:<name>_nether} → {@code timesmp:<name>}</li>
 *   <li>main overworld / {@code minecraft:the_nether} → vanilla (untouched)</li>
 * </ul>
 *
 * The vanilla exit-portal search/creation is reused through
 * {@link NetherPortalBlockInvoker}, only the destination level changes.
 */
@Mixin(NetherPortalBlock.class)
public abstract class NetherPortalBlockMixin {

	@Inject(method = "getPortalDestination(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/portal/TeleportTransition;",
			at = @At("HEAD"), cancellable = true)
	private void claimmap$perWorldNether(ServerLevel level, Entity entity, BlockPos pos,
			CallbackInfoReturnable<TeleportTransition> cir) {
		ResourceKey<Level> destKey = PortalRouting.netherDestination(level.dimension());
		if (destKey == null) return; // vanilla handles the main world
		MinecraftServer server = level.getServer();
		ServerLevel dest = server.getLevel(destKey);
		if (dest == null) {
			// The world has no Nether dimension loaded: never teleport.
			cir.setReturnValue(null);
			return;
		}
		WorldBorder border = dest.getWorldBorder();
		double scale = DimensionType.getTeleportationScale(level.dimensionType(), dest.dimensionType());
		BlockPos clamped = border.clampToBounds(
				entity.getX() * scale, entity.getY(), entity.getZ() * scale);
		TeleportTransition transition = ((NetherPortalBlockInvoker) (Object) this)
				.claimmap$getExitPortal(dest, entity, pos, clamped,
						PortalRouting.isNetherDimension(dest.dimension()), border);
		cir.setReturnValue(transition);
	}
}
