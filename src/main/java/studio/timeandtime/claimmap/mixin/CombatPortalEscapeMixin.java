package studio.timeandtime.claimmap.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.portal.TeleportTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Walking through a Nether/End portal is not an escape from a fight.
 *
 * <p>{@code Entity#handlePortal()} sets the portal cooldown and then calls
 * {@link Entity#teleportToPortalDestination}. Only block portals go through
 * that method; {@code /tp}, {@code /home}, {@code /tpa} and every other
 * command call {@code Entity#teleport(TeleportTransition)} directly. So this
 * injection fires for portal travel and for nothing else.
 *
 * <p>Before this, a player who took a hit and then walked back through the End
 * portal was killed by the combat-tag rule ("หนีการต่อสู้ (เปลี่ยนมิติ)") — two
 * players died that way on 2026-12-18 right after coming home from the End.
 * Using a portal is normal travel in an open world, not fleeing, so it is
 * exempt: the tag keeps running and still kills on a logout or a command
 * teleport.
 */
@Mixin(Entity.class)
public abstract class CombatPortalEscapeMixin {

	@Inject(method = "teleportToPortalDestination", at = @At("HEAD"))
	private void timesmp$portalIsNotAnEscape(ServerLevel sourceLevel, TeleportTransition transition,
			CallbackInfo ci) {
		if (!((Object) this instanceof ServerPlayer player)) return;
		var combat = studio.timeandtime.claimmap.ClaimMap.combatTag();
		if (combat != null) combat.exemptNextLevelChange(player.getUUID());
	}
}
