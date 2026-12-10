package studio.timeandtime.claimmap.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Exposes {@link NetherPortalBlock}'s private {@code getExitPortal} so a
 * managed world's portal can find/create its exit portal in the world's own
 * Nether dimension instead of the vanilla {@code minecraft:the_nether}.
 */
@Mixin(NetherPortalBlock.class)
public interface NetherPortalBlockInvoker {

	@Invoker("getExitPortal")
	TeleportTransition claimmap$getExitPortal(ServerLevel level, Entity entity, BlockPos enterPos,
			BlockPos clampedPos, boolean isNether, WorldBorder border);
}
