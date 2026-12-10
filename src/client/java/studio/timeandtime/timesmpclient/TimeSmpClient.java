package studio.timeandtime.timesmpclient;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

public final class TimeSmpClient implements ClientModInitializer {
	public static final String MOD_ID = "timesmp-client";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);
	private static boolean wasMDown = false;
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

	// InputConstants.isKeyDown changed across versions: MC 26.2 takes
	// (Window, int) keyed by a GLFW keycode, while MC 26.3 uses SDL and takes a
	// single int scancode. Resolve the overload reflectively so one source tree
	// compiles for both, and pass InputConstants.KEY_M (the per-version constant).
	private static Method keyDownMethod;
	private static boolean keyDownResolved;

	private static boolean isKeyDown(Minecraft client) {
		if (client == null) return false;
		if (!keyDownResolved) {
			keyDownResolved = true;
			for (Method m : InputConstants.class.getMethods()) {
				if (!m.getName().equals("isKeyDown") || m.getReturnType() != boolean.class) continue;
				Class<?>[] p = m.getParameterTypes();
				if ((p.length == 1 && p[0] == int.class) || (p.length == 2 && p[1] == int.class)) {
					keyDownMethod = m;
					break;
				}
			}
		}
		if (keyDownMethod == null) return false;
		try {
			if (keyDownMethod.getParameterCount() == 1) {
				return (Boolean) keyDownMethod.invoke(null, InputConstants.KEY_M);
			}
			return (Boolean) keyDownMethod.invoke(null, client.getWindow(), InputConstants.KEY_M);
		} catch (Exception e) {
			return false;
		}
	}

	@Override
	public void onInitializeClient() {
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			if (client.player == null || hasOpenScreen(client)) {
				wasMDown = false;
				return;
			}
			boolean down = isKeyDown(client);
			if (down && !wasMDown) {
				openScreen(client, new TimeSmpHubScreen());
			}
			wasMDown = down;
		});
		LOGGER.info("[timesmp-client] Initialized TimeSMP Skin & Quick Hub Client Mod (press M)");
	}
}
