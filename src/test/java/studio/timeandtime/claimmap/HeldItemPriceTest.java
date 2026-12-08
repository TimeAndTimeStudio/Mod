package studio.timeandtime.claimmap;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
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
}
