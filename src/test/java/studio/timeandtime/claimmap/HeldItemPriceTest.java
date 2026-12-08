package studio.timeandtime.claimmap;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The action-bar line shown for the held item. Pure string building, so no
 * live registry or Minecraft server is needed.
 */
class HeldItemPriceTest {
	@Test
	void showsSellAndWarehousePriceWithStock() {
		String line = HeldItemPriceTicker.format("Diamond", 1250, 6250, 3, "Eria");
		assertTrue(line.contains("Diamond"), line);
		assertTrue(line.contains("ขาย"), line);
		assertTrue(line.contains("12.50"), line);
		assertTrue(line.contains("คลัง"), line);
		assertTrue(line.contains("62.50"), line);
		assertTrue(line.contains("×3"), line);
	}

	@Test
	void sellOnlyWhenWarehouseIsEmpty() {
		String line = HeldItemPriceTicker.format("Cobblestone", 100, 0, 0, "Eria");
		assertTrue(line.contains("ขาย"), line);
		assertFalse(line.contains("คลัง"), line);
	}

	@Test
	void warehouseOnlyWhenShopHasNoSellPrice() {
		String line = HeldItemPriceTicker.format("Diamond", 0, 6250, 7, "Eria");
		assertFalse(line.contains("ขาย"), line);
		assertTrue(line.contains("คลัง"), line);
		assertTrue(line.contains("×7"), line);
	}

	@Test
	void currencyIsAppended() {
		String line = HeldItemPriceTicker.format("Dirt", 150, 0, 0, "Baht");
		assertTrue(line.contains("1.50 Baht"), line);
	}

	// ---- ShowState: show for 3s, then turn off ------------------------------

	private static final long SHOW_MS = 3_000L;

	@Test
	void showsOnceThenStaysOffUntilAnotherItem() {
		HeldItemPriceTicker.ShowState s = new HeldItemPriceTicker.ShowState();
		long t0 = 0;

		// Selecting a priced item shows its line.
		assertEquals("LINE-A", s.update("minecraft:diamond", "LINE-A", t0, SHOW_MS));
		// Still inside the window: no repeat.
		assertNull(s.update("minecraft:diamond", "LINE-A", t0 + 1_000, SHOW_MS));
		// 3 seconds over: turn off.
		assertEquals("", s.update("minecraft:diamond", "LINE-A", t0 + SHOW_MS, SHOW_MS));
		// Same item afterwards: stays off.
		assertNull(s.update("minecraft:diamond", "LINE-A", t0 + 10_000, SHOW_MS));
		// Selecting another item shows its price again.
		assertEquals("LINE-B", s.update("minecraft:stone", "LINE-B", t0 + 11_000, SHOW_MS));
	}

	@Test
	void emptyHandClearsOnlyWhenTheLineIsOn() {
		HeldItemPriceTicker.ShowState s = new HeldItemPriceTicker.ShowState();

		// Nothing selected yet: no send.
		assertNull(s.update(null, null, 0, SHOW_MS));

		s.update("minecraft:diamond", "LINE", 0, SHOW_MS);
		// Hand emptied while visible: clear immediately.
		assertEquals("", s.update(null, null, 1_000, SHOW_MS));
		// Hand stays empty: no repeat.
		assertNull(s.update(null, null, 2_000, SHOW_MS));
	}

	@Test
	void priceChangeWhileVisibleRefreshesTextButKeepsDeadline() {
		HeldItemPriceTicker.ShowState s = new HeldItemPriceTicker.ShowState();

		s.update("minecraft:diamond", "OLD", 0, SHOW_MS);
		// Price moved within the 3s window: new text, window not restarted.
		assertEquals("NEW", s.update("minecraft:diamond", "NEW", 2_000, SHOW_MS));
		// Deadline is still measured from the original selection.
		assertEquals("", s.update("minecraft:diamond", "NEW", 3_500, SHOW_MS));
	}

	@Test
	void turningOffTwiceSendsNothing() {
		HeldItemPriceTicker.ShowState s = new HeldItemPriceTicker.ShowState();
		s.update("minecraft:diamond", "LINE", 0, SHOW_MS);

		assertEquals("", s.clear());
		assertNull(s.clear());
	}
}
