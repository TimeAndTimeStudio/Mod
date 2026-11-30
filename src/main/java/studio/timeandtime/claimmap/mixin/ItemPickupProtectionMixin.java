package studio.timeandtime.claimmap.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import studio.timeandtime.claimmap.ClaimMap;

/**
 * A player receives 30 seconds of spawn protection when entering a world.
 * During that window they must not be able to vacuum items (which would let a
 * protected player steal drops while nobody can damage them).
 */
@Mixin(ItemEntity.class)
public abstract class ItemPickupProtectionMixin {

	@Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
	private void timesmp$blockPickupWhileProtected(Player player, CallbackInfo ci) {
		if (!(player instanceof ServerPlayer serverPlayer)) return;
		ClaimMap map = ClaimMap.instance();
		if (map == null || map.spawnProtection() == null) return;
		if (map.spawnProtection().isProtected(serverPlayer.getUUID())) {
			ci.cancel();
		}
	}
}
