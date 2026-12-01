package studio.timeandtime.claimmap.mixin;

import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import studio.timeandtime.claimmap.VirtualChestMenu;

/**
 * Keeps the mouse cursor where the player left it when one of the mod's virtual
 * GUIs switches to another screen (next page, back, a sub-menu, ...).
 *
 * <p>Vanilla {@link ServerPlayer#openMenu(net.minecraft.world.MenuProvider)} sends
 * a "container close" packet first while another container is open. The client
 * then drops back to the game (which re-centers the grabbed cursor) before the
 * next screen arrives, so the pointer jumps to the middle of the window. When the
 * menu being replaced is one of our {@link VirtualChestMenu}s we run the same
 * server-side cleanup ({@code doCloseContainer}) without the close packet, so the
 * client swaps screens directly and the cursor stays in place.</p>
 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerOpenMenuMixin {
	@Redirect(
			method = "openMenu",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;closeContainer()V")
	)
	private void timesmp$keepCursorWhenSwitchingGui(ServerPlayer player) {
		if (player.containerMenu instanceof VirtualChestMenu) {
			// Same cleanup as closeContainer(), minus the packet that would
			// recenter the client cursor.
			player.doCloseContainer();
		} else {
			player.closeContainer();
		}
	}
}