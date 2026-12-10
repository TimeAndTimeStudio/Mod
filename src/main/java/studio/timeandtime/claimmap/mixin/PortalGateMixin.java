package studio.timeandtime.claimmap.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Portal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import studio.timeandtime.claimmap.PortalGate;

/**
 * Stops an entity from entering the Nether/The End when access is closed.
 * The main world uses {@code world/world.json} and the vanilla shared
 * dimensions; a managed world uses its own {@code world.json} and its own
 * {@code timesmp:<name>_nether} / {@code timesmp:<name>_end} dimensions.
 * Leaving the Nether/End through the exit portal is not blocked.
 *
 * <p>Cancelling at {@code HEAD} never sets the entity's portal processor, so
 * the transition timer never starts and no teleport happens. The decision is
 * delegated to {@link PortalGate#shouldBlockPortal(Entity, Portal)}, which also
 * checks the current level's {@code WorldConfig}.
 */
@Mixin(Entity.class)
public abstract class PortalGateMixin {

	@Inject(method = "setAsInsidePortal", at = @At("HEAD"), cancellable = true)
	private void timesmp$blockClosedDimensionPortal(Portal portal, BlockPos pos, CallbackInfo ci) {
		Entity self = (Entity) (Object) this;
		if (PortalGate.shouldBlockPortal(self, portal)) {
			ci.cancel();
		}
	}
}
