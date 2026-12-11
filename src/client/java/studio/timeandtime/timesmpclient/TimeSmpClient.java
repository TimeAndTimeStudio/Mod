package studio.timeandtime.timesmpclient;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

public final class TimeSmpClient implements ClientModInitializer {
	public static final String MOD_ID = "timesmp-client";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	/**
	 * Opens the Quick Hub. Registered as a real key mapping (default {@code M}) so
	 * players can rebind it from Options → Controls → Key Binds instead of being
	 * locked to {@code M}.
	 */
	public static KeyMapping openHubKey;

	private static Method setScreenMethod;
	private static Field screenField;
	private static boolean resolved;

	private static void resolveScreenApi() {
		if (resolved) return;
		resolved = true;
		for (Method m : Minecraft.class.getMethods()) {
			if (m.getParameterCount() == 1 && m.getParameterTypes()[0] == Screen.class && m.getReturnType() == void.class) {
				setScreenMethod = m;
				break;
			}
		}
		for (Field f : Minecraft.class.getDeclaredFields()) {
			if (f.getType() == Screen.class) {
				f.setAccessible(true);
				screenField = f;
				break;
			}
		}
	}

	static boolean hasOpenScreen(Minecraft client) {
		resolveScreenApi();
		if (client == null || screenField == null) return false;
		try {
			return screenField.get(client) != null;
		} catch (Exception e) {
			return false;
		}
	}

	static void openScreen(Minecraft client, Screen screen) {
		resolveScreenApi();
		if (client == null || setScreenMethod == null) return;
		try {
			setScreenMethod.invoke(client, screen);
		} catch (Exception e) {
			LOGGER.warn("[timesmp-client] Failed to open screen: {}", e.getMessage());
		}
	}

	@Override
	public void onInitializeClient() {
		// Registered during init (not a static initializer) so it never runs before
		// the client is ready to accept key mappings.
		openHubKey = KeyMappingHelper.registerKeyMapping(
				new KeyMapping("key.timesmp.hub", InputConstants.KEY_M, KeyMapping.Category.MISC));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			if (openHubKey == null) return;
			while (openHubKey.consumeClick()) {
				if (client.player != null && !hasOpenScreen(client)) {
					openScreen(client, new TimeSmpHubScreen());
				}
			}
		});
		LOGGER.info("[timesmp-client] Initialized TimeSMP Skin & Quick Hub Client Mod (rebindable key, default M)");
	}
}
