package studio.timeandtime.claimmap.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import org.lwjgl.glfw.GLFW;

/**
 * Client-side entrypoint for Time SMP: binds the M key to open the Time SMP Quick Hub.
 */
public final class TimeSmpClient implements ClientModInitializer {
	private static KeyMapping openHubKey;

	@Override
	public void onInitializeClient() {
		openHubKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
				"key.timesmp.hub",
				InputConstants.Type.KEYSYM,
				GLFW.GLFW_KEY_M,
				KeyMapping.Category.MISC
		));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (openHubKey.consumeClick()) {
				if (client.player != null && client.screen == null) {
					client.setScreen(new TimeSmpHubScreen());
				}
			}
		});
	}
}
