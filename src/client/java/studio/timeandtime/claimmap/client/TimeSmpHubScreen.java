package studio.timeandtime.claimmap.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * One-click Time SMP Quick Hub screen (opened with key M).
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

		// Row 1: Trading
		addCmd(left, top, bw, bh, "§aขายของ (/sell)", "sell");
		addCmd(mid, top, bw, bh, "§6ตลาด & คลัง (/buy)", "buy");
		addCmd(right, top, bw, bh, "§eประมูล (/ah)", "ah");

		// Row 2: Quick List (Sell/AH) / Mail / Pay
		int r2 = top + bh + gapY;
		this.addRenderableWidget(Button.builder(Component.literal("§a§lตั้งราคาขาย/AH"), btn -> {
			if (this.minecraft != null) this.minecraft.setScreen(new QuickSellAhScreen(this));
		}).bounds(left, r2, bw, bh).build());
		addCmd(mid, r2, bw, bh, "§bกล่องพัสดุ (/mail)", "mail");
		this.addRenderableWidget(Button.builder(Component.literal("§dโอนเงินด่วน (/pay)"), btn -> {
			if (this.minecraft != null) this.minecraft.setScreen(new QuickPayScreen(this));
		}).bounds(right, r2, bw, bh).build());

		// Row 3: Travel & Money
		int r3 = r2 + bh + gapY;
		addCmd(left, r3, bw, bh, "§eบ้านของฉัน (/home)", "home");
		addCmd(mid, r3, bw, bh, "§bเลือกโลก (/wo)", "wo");
		addCmd(right, r3, bw, bh, "§aเช็กเงิน (/m)", "m");

		// Row 4: Info & Images
		int r4 = r3 + bh + gapY;
		addCmd(left, r4, bw, bh, "§6อันดับ (/sb)", "sb");
		addCmd(mid, r4, bw, bh, "§dรูปภาพ (/img)", "img");
		this.addRenderableWidget(Button.builder(Component.literal("§7ปิดหน้าต่าง"), btn -> this.onClose())
				.bounds(right, r4, bw, bh).build());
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
