package studio.timeandtime.timesmpclient;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class TimeSmpClient implements ClientModInitializer {
	public static final String MOD_ID = "timesmp-client";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
	private static boolean wasMDown = false;

	@Override
	public void onInitializeClient() {
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			if (client.player == null || client.screen != null) {
				wasMDown = false;
				return;
			}
			boolean down = InputConstants.isKeyDown(client.getWindow(), GLFW.GLFW_KEY_M);
			if (down && !wasMDown) {
				client.setScreen(new TimeSmpHubScreen());
			}
			wasMDown = down;
		});
		LOGGER.info("[timesmp-client] Initialized TimeSMP Skin & Quick Hub Client Mod (press M)");
	}
}
