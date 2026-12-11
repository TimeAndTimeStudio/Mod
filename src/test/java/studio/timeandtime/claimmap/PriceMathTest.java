package studio.timeandtime.claimmap;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PriceMathTest {
	private static final int SELL = 70;
	private static final int BUY = 130;

	@Test
	void buyIsAlwaysAboveSellForTypicalBases() {
		long[] bases = {1, 2, 3, 10, 99, 1000, EconomyManager.MAX_MONEY};
		for (long base : bases) {
			long sell = PriceMath.sellPrice(base, SELL);
			long buy = PriceMath.buyPrice(base, SELL, BUY);
			assertTrue(sell >= 1, "sell >= 1 for base " + base);
			assertTrue(buy > sell, "buy > sell for base " + base + " (buy=" + buy + ", sell=" + sell + ")");
		}
	}

	@Test
	void randomBasesNeverAllowArbitrage() {
		Random rnd = new Random(20261114L);
		for (int i = 0; i < 100_000; i++) {
			long base = 1 + (long) (rnd.nextDouble() * (EconomyManager.MAX_MONEY - 1));
			long sell = PriceMath.sellPrice(base, SELL);
			long buy = PriceMath.buyPrice(base, SELL, BUY);
			assertTrue(buy > sell, "arbitrage at base " + base + ": buy=" + buy + " sell=" + sell);
		}
	}

	@Test
	void percentageBoundariesStaySafe() {
		// sell=100: sell price equals the base, buy must still be strictly higher.
		for (long base : new long[]{1, 7, 99, 1000}) {
			long sell = PriceMath.sellPrice(base, 100);
			long buy = PriceMath.buyPrice(base, 100, 101);
			assertTrue(buy > sell, "base " + base);
		}
	}

	@Test
	void percentValidationRejectsUnsafeCombos() {
		assertTrue(PriceMath.validPercents(70, 130));
		assertTrue(PriceMath.validPercents(100, 101));
		assertFalse(PriceMath.validPercents(100, 100), "equal percents would allow break-even loops");
		assertFalse(PriceMath.validPercents(90, 80), "sell above buy is arbitrage");
		assertFalse(PriceMath.validPercents(0, 130));
		assertFalse(PriceMath.validPercents(101, 130));
		assertFalse(PriceMath.validPercents(70, 99));
	}

	@Test
	void zeroBaseHasNoPrice() {
		assertTrue(PriceMath.sellPrice(0, SELL) == 0);
		assertTrue(PriceMath.sellPrice(-5, SELL) == 0);
	}

	@Test
	void warehousePriceIsFiveTimesTheBuyPriceAndRoundsUp() {
		assertTrue(PriceMath.warehouseUnitPrice(0, 5, 0) == 0);
		assertTrue(PriceMath.warehouseUnitPrice(7_000, 5, 0) == 35_000);
		assertTrue(PriceMath.warehouseUnitPrice(7_000, 5, 64) == 57_400);
		assertTrue(PriceMath.warehouseUnitPrice(7_000, 5, 300) == 140_000);
		// 1 * 5 * 1.01 = 5.05 -> 6 (ceil), never below the 5x base
		assertTrue(PriceMath.warehouseUnitPrice(1, 5, 1) == 6);
	}

	@Test
	void warehousePriceIsAlwaysAboveTheBuyPrice() {
		Random rnd = new Random(20261204L);
		for (int i = 0; i < 10_000; i++) {
			long sell = 1 + (long) (rnd.nextDouble() * 1_000_000);
			int surge = rnd.nextInt(301);
			long price = PriceMath.warehouseUnitPrice(sell, 5, surge);
			assertTrue(price > sell, "sell=" + sell + " price=" + price + " surge=" + surge);
		}
	}

	@Test
	void enchantPointsSumLevelTimesAnvilCost() {
		// Sharpness V (cost 1) + Mending (cost 8) = 5 + 8 = 13.
		var levels = java.util.List.of(
				new PriceMath.EnchantLevel(1, 5),
				new PriceMath.EnchantLevel(8, 1));
		assertTrue(PriceMath.enchantPoints(levels) == 13L);
		assertTrue(PriceMath.enchantPoints(java.util.List.of()) == 0L);
		assertTrue(PriceMath.enchantPoints(null) == 0L);
		// Non-positive parts add nothing.
		assertTrue(PriceMath.enchantPoints(java.util.List.of(
				new PriceMath.EnchantLevel(0, 5),
				new PriceMath.EnchantLevel(3, 0))) == 0L);
	}

	@Test
	void enchantBonusIsCappedAndClamped() {
		// 10% per point, cap 200%: 13 points -> 130%.
		assertTrue(PriceMath.enchantBonusPercent(13, 10, 200) == 130);
		// 40 points would be 400%, clamped to the 200% cap.
		assertTrue(PriceMath.enchantBonusPercent(40, 10, 200) == 200);
		// No points / disabled (perLevel or cap 0) adds nothing.
		assertTrue(PriceMath.enchantBonusPercent(0, 10, 200) == 0);
		assertTrue(PriceMath.enchantBonusPercent(13, 0, 200) == 0);
		assertTrue(PriceMath.enchantBonusPercent(13, 10, 0) == 0);
	}

	@Test
	void applyPercentRoundsDownAndSaturates() {
		// 100 + 130 bonus = 230% of 7 -> 16.1 -> 16.
		assertTrue(PriceMath.applyPercent(7L, 230L) == 16L);
		assertTrue(PriceMath.applyPercent(100L, 100L) == 100L);
		assertTrue(PriceMath.applyPercent(0L, 230L) == 0L);
		assertTrue(PriceMath.applyPercent(7L, 0L) == 0L);
		assertTrue(PriceMath.applyPercent(Long.MAX_VALUE, 200L) == Long.MAX_VALUE);
	}
}
