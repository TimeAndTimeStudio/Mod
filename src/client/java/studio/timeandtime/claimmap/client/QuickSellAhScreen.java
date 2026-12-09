package studio.timeandtime.claimmap.client;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Quick Sell / Auction House listing screen for the item held in main hand.
 * Supports:
 * - Player Market: /sell <price>
 * - Auction House: /ah sell <startPrice> <hours>
 */
public final class QuickSellAhScreen extends Screen {
	private final Screen parent;
	private boolean auctionMode;
	private EditBox priceBox;
	private EditBox hoursBox;
	private Button marketTabBtn;
	private Button ahTabBtn;
	private Button confirmBtn;

	public QuickSellAhScreen(Screen parent) {
		this(parent, false);
	}

	public QuickSellAhScreen(Screen parent, boolean auctionMode) {
		super(Component.literal("§6§lตั้งราคาขาย / ลงประมูล AH (ของในมือ)"));
		this.parent = parent;
		this.auctionMode = auctionMode;
	}

	@Override
	protected void init() {
		int cx = this.width / 2;
		int top = Math.max(36, this.height / 2 - 84);

		// Mode selector row
		marketTabBtn = this.addRenderableWidget(Button.builder(
				Component.literal(auctionMode ? "§7ขายตลาด (/sell)" : "§a§l● ขายตลาด (/sell)"),
				btn -> setMode(false)
		).bounds(cx - 102, top, 100, 20).build());

		ahTabBtn = this.addRenderableWidget(Button.builder(
				Component.literal(auctionMode ? "§e§l● ลงประมูล (/ah)" : "§7ลงประมูล (/ah)"),
				btn -> setMode(true)
		).bounds(cx + 2, top, 100, 20).build());

		// Price input
		priceBox = new EditBox(this.font, cx - 102, top + 26, 204, 20, Component.literal("ราคา"));
		priceBox.setHint(Component.literal("กรอกราคา เช่น 500"));
		this.addRenderableWidget(priceBox);

		// Quick price buttons
		int[] presets = {100, 500, 1000, 5000};
		for (int i = 0; i < presets.length; i++) {
			int amt = presets[i];
			this.addRenderableWidget(Button.builder(Component.literal("+" + amt), btn -> addPrice(amt))
					.bounds(cx - 102 + i * 52, top + 52, 48, 20).build());
		}

		// Hours input (for AH mode)
		hoursBox = new EditBox(this.font, cx - 102, top + 78, 96, 20, Component.literal("ชั่วโมงประมูล"));
		hoursBox.setValue("24");
		hoursBox.setHint(Component.literal("ชม. (AH)"));
		hoursBox.visible = auctionMode;
		this.addRenderableWidget(hoursBox);

		int[] hourPresets = {6, 12, 24};
		for (int i = 0; i < hourPresets.length; i++) {
			int h = hourPresets[i];
			Button hb = this.addRenderableWidget(Button.builder(Component.literal(h + "h"), btn -> {
				setMode(true);
				hoursBox.setValue(Integer.toString(h));
			}).bounds(cx - 2 + i * 35, top + 78, 33, 20).build());
			hb.visible = auctionMode;
		}

		// Clear price + Confirm + Back
		int bottomY = top + 108;
		confirmBtn = this.addRenderableWidget(Button.builder(
				Component.literal(auctionMode ? "§eยืนยันลงประมูล AH" : "§aยืนยันลงขายตลาด"),
				btn -> submit()
		).bounds(cx - 102, bottomY, 130, 22).build());

		this.addRenderableWidget(Button.builder(Component.literal("§7ล้าง"), btn -> priceBox.setValue(""))
				.bounds(cx + 32, bottomY, 34, 22).build());

		this.addRenderableWidget(Button.builder(Component.literal("§7กลับ"), btn -> {
			if (this.minecraft != null) this.minecraft.setScreen(parent);
		}).bounds(cx + 68, bottomY, 34, 22).build());
	}

	private void setMode(boolean ah) {
		if (this.auctionMode == ah) return;
		String prevPrice = priceBox != null ? priceBox.getValue() : "";
		String prevHours = hoursBox != null ? hoursBox.getValue() : "24";
		this.auctionMode = ah;
		this.rebuildWidgets();
		if (priceBox != null) priceBox.setValue(prevPrice);
		if (hoursBox != null) hoursBox.setValue(prevHours);
	}

	private void addPrice(int delta) {
		long cur = 0;
		try {
			String s = priceBox.getValue().trim();
			if (!s.isEmpty()) cur = Long.parseLong(s);
		} catch (NumberFormatException ignored) {
		}
		priceBox.setValue(Long.toString(cur + delta));
	}

	private void submit() {
		String price = priceBox.getValue().trim();
		if (price.isEmpty()) return;
		if (auctionMode) {
			String hours = hoursBox.getValue().trim();
			if (hours.isEmpty()) hours = "24";
			TimeSmpHubScreen.sendCommand("ah sell " + price + " " + hours);
		} else {
			TimeSmpHubScreen.sendCommand("sell " + price);
		}
		this.onClose();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
