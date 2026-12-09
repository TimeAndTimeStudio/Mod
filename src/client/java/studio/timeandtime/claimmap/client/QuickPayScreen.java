package studio.timeandtime.claimmap.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Quick Pay screen: pick an online player and tap quick amount buttons to send /pay.
 */
public final class QuickPayScreen extends Screen {
	private final Screen parent;
	private EditBox targetBox;
	private EditBox amountBox;

	public QuickPayScreen(Screen parent) {
		super(Component.literal("§d§lโอนเงินด่วน (/pay)"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		int cx = this.width / 2;
		int top = Math.max(36, this.height / 2 - 75);

		targetBox = new EditBox(this.font, cx - 100, top, 200, 20, Component.literal("ชื่อผู้รับ"));
		targetBox.setHint(Component.literal("ชื่อผู้รับ (หรือกดเลือกด้านล่าง)"));
		this.addRenderableWidget(targetBox);

		amountBox = new EditBox(this.font, cx - 100, top + 26, 200, 20, Component.literal("จำนวนเงิน"));
		amountBox.setHint(Component.literal("จำนวนเงิน เช่น 1000"));
		this.addRenderableWidget(amountBox);

		// Quick amount buttons
		int[] presets = {100, 500, 1000, 5000};
		for (int i = 0; i < presets.length; i++) {
			int amt = presets[i];
			this.addRenderableWidget(Button.builder(Component.literal("+" + amt), btn -> addAmount(amt))
					.bounds(cx - 100 + i * 51, top + 52, 48, 20).build());
		}

		// Online player quick-pick buttons (up to 6)
		List<String> online = onlineOtherPlayers();
		int maxShow = Math.min(6, online.size());
		for (int i = 0; i < maxShow; i++) {
			String name = online.get(i);
			int col = i % 3;
			int row = i / 3;
			this.addRenderableWidget(Button.builder(Component.literal("§f" + name), btn -> targetBox.setValue(name))
					.bounds(cx - 100 + col * 68, top + 78 + row * 22, 64, 20).build());
		}

		int bottomY = top + 128;
		this.addRenderableWidget(Button.builder(Component.literal("§aยืนยันโอนเงิน"), btn -> {
			String target = targetBox.getValue().trim();
			String amt = amountBox.getValue().trim();
			if (!target.isEmpty() && !amt.isEmpty()) {
				TimeSmpHubScreen.sendCommand("pay " + target + " " + amt);
				this.onClose();
			}
		}).bounds(cx - 100, bottomY, 96, 22).build());

		this.addRenderableWidget(Button.builder(Component.literal("§7ย้อนกลับ"), btn -> {
			if (this.minecraft != null) this.minecraft.setScreen(parent);
		}).bounds(cx + 4, bottomY, 96, 22).build());
	}

	private void addAmount(int delta) {
		long cur = 0;
		try {
			String s = amountBox.getValue().trim();
			if (!s.isEmpty()) cur = Long.parseLong(s);
		} catch (NumberFormatException ignored) {
		}
		amountBox.setValue(Long.toString(cur + delta));
	}

	private static List<String> onlineOtherPlayers() {
		List<String> out = new ArrayList<>();
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.player.connection == null) return out;
		String self = mc.player.getGameProfile().name();
		for (PlayerInfo info : mc.player.connection.getOnlinePlayers()) {
			String n = info.getProfile().name();
			if (n != null && !n.equalsIgnoreCase(self)) out.add(n);
		}
		return out;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
