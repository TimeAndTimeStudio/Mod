package studio.timeandtime.timesmpclient;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * One-click Time SMP Quick Hub screen (opened with key M).
 *
 * <p>Mirrors the TML Android SMP hub: the same short labels and grid, with the
 * money button removed (the balance is already shown in the Tab list footer).
 * "List $" and "AH $" open the price-listing screen; "Pay" runs {@code /pay}
 * with no arguments so the server offers the TWhite names to click.
 */
public final class TimeSmpHubScreen extends Screen {
	public TimeSmpHubScreen() {
		super(Component.literal("§6§lTime SMP Quick Hub"));
	}

	@Override
	protected void init() {
		int cx = this.width / 2;
		int top = Math.max(36, this.height / 2 - 78);
		int bw = 112;
		int bh = 22;
		int gapX = 8;
		int gapY = 6;

		int left = cx - bw - gapX - bw / 2;
		int mid = cx - bw / 2;
		int right = cx + bw / 2 + gapX;

		// Row 1: Sell / Buy / AH
		addCmd(left, top, bw, bh, "§aSell", "sell");
		addCmd(mid, top, bw, bh, "§6Buy", "buy");
		addCmd(right, top, bw, bh, "§eAH", "ah");

		// Row 2: Mail / Home / World
		int r2 = top + bh + gapY;
		addCmd(left, r2, bw, bh, "§bMail", "mail");
		addCmd(mid, r2, bw, bh, "§eHome", "home");
		addCmd(right, r2, bw, bh, "§bWorld", "wo");

		// Row 3: SB / Pay / Img  (Money removed — balance is in the Tab list)
		int r3 = r2 + bh + gapY;
		addCmd(left, r3, bw, bh, "§6SB", "sb");
		addCmd(mid, r3, bw, bh, "§dPay", "pay");
		addCmd(right, r3, bw, bh, "§dImg", "img");

		// Row 4: Price / List $ / AH $
		int r4 = r3 + bh + gapY;
		addCmd(left, r4, bw, bh, "§6Price", "price");
		this.addRenderableWidget(Button.builder(Component.literal("§aList $"), btn -> {
			TimeSmpClient.openScreen(this.minecraft, new QuickSellAhScreen(this, false));
		}).bounds(mid, r4, bw, bh).build());
		this.addRenderableWidget(Button.builder(Component.literal("§eAH $"), btn -> {
			TimeSmpClient.openScreen(this.minecraft, new QuickSellAhScreen(this, true));
		}).bounds(right, r4, bw, bh).build());

		// Row 5: Order + Map — mirroring the TML Android SMP hub; Order runs /order.
		int r5 = r4 + bh + gapY;
		addCmd(left, r5, bw, bh, "§dOrder", "order");
		int mapW = (right + bw) - mid;
		addCmd(mid, r5, mapW, bh, "§aMap", "map");

		// Row 6: TPA — opens the vanilla /tpa flow (server lists the TWhite names).
		int r6 = r5 + bh + gapY;
		addCmd(left, r6, bw * 3 + gapX * 2, bh, "§5TPA", "tpa");
	}

	private void addCmd(int x, int y, int w, int h, String label, String command) {
		this.addRenderableWidget(Button.builder(Component.literal(label), btn -> {
			sendCommand(command);
			this.onClose();
		}).bounds(x, y, w, h).build());
	}

	static void sendCommand(String command) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null && mc.player.connection != null) {
			mc.player.connection.sendCommand(command);
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
