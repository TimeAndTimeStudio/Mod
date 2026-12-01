package studio.timeandtime.claimmap.mixin;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import studio.timeandtime.claimmap.TabListManager;

/**
 * Supplies the per-world Tab list label and sort order.
 *
 * <p>In 26.3 {@code ServerPlayer#getTabListDisplayName} returns {@code null} and
 * {@code getTabListOrder} returns {@code 0} and neither has a backing field, so
 * {@code ClientboundPlayerInfoUpdatePacket.Entry(ServerPlayer)} cannot be
 * customised from the server side. These are the only callers of the two
 * getters, which makes overriding them safe.
 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerTabListMixin {

	@Inject(method = "getTabListDisplayName", at = @At("RETURN"), cancellable = true)
	private void timesmp$tabListDisplayName(CallbackInfoReturnable<Component> cir) {
		cir.setReturnValue(TabListManager.displayNameFor((ServerPlayer) (Object) this));
	}

	@Inject(method = "getTabListOrder", at = @At("RETURN"), cancellable = true)
	private void timesmp$tabListOrder(CallbackInfoReturnable<Integer> cir) {
		cir.setReturnValue(TabListManager.orderFor((ServerPlayer) (Object) this));
	}
}
