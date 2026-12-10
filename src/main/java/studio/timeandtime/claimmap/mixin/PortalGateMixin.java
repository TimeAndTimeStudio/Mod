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
 * Stops an entity from entering a portal whose destination dimension is closed
 * — either server-wide ({@code config/timesmp/setting.json}) or just for the
 * world the entity is currently in ({@code world.json}, e.g. the {@code find}
 * world closes the Nether and The End).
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
