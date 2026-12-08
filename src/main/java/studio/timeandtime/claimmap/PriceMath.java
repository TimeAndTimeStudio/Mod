package studio.timeandtime.claimmap;

/**
 * Shop price arithmetic (PHASES.md 4.2). Pure {@code long} math so it can be
 * tested without Minecraft. Guarantees {@code buyPrice > sellPrice >= 1}, which
 * makes buy-then-sell-back a guaranteed loss (no arbitrage).
 */
public final class PriceMath {
	private PriceMath() {
	}

	/** @return floor(base * sellPercent / 100), at least 1. */
	public static long sellPrice(long base, int sellPercent) {
		if (base < 1) return 0;
		long raw;
		try {
			raw = Math.multiplyExact(base, (long) sellPercent);
		} catch (ArithmeticException e) {
			return Long.MAX_VALUE;
		}
		return Math.max(1L, raw / 100L);
	}

	/** @return ceil(base * buyPercent / 100), always greater than the sell price. */
	public static long buyPrice(long base, int sellPercent, int buyPercent) {
		long sell = sellPrice(base, sellPercent);
		long raw;
		try {
			raw = Math.multiplyExact(base, (long) buyPercent);
		} catch (ArithmeticException e) {
			raw = Long.MAX_VALUE;
		}
		long buy = raw / 100L + (raw % 100L == 0 ? 0 : 1); // ceilDiv for positives
		long floor = sell == Long.MAX_VALUE ? Long.MAX_VALUE : sell + 1;
		return Math.max(floor, buy);
	}

	/**
	 * Price of one unit in the server-warehouse shop.
	 *
	 * <p>{@code ceil(sellUnit * multiplier * (100 + surgePercent) / 100)}, never
	 * below {@code sellUnit * multiplier}. Because the multiplier is at least 2,
	 * buying from the warehouse and selling the same item back to the server is
	 * always a loss (no arbitrage).
	 */
	public static long warehouseUnitPrice(long sellUnit, int multiplier, int surgePercent) {
		if (sellUnit < 1 || multiplier < 1) return 0;
		long base;
		try {
			base = Math.multiplyExact(sellUnit, (long) multiplier);
		} catch (ArithmeticException e) {
			return Long.MAX_VALUE;
		}
		long percent = 100L + Math.max(0, surgePercent);
		long raw;
		try {
			raw = Math.multiplyExact(base, percent);
		} catch (ArithmeticException e) {
			return Long.MAX_VALUE;
		}
		long surged = raw / 100L + (raw % 100L == 0 ? 0 : 1);
		return Math.max(base, surged);
	}

	/** Percentages accepted by the config (and required for the no-arbitrage rule). */
	public static boolean validPercents(int sellPercent, int buyPercent) {
		return sellPercent >= 1 && sellPercent <= 100 && buyPercent >= 100 && sellPercent < buyPercent;
	}

	/** Scales a positive unit price by a durability fraction (0..1); 0 if broken, else at least 1. */
	public static long scaleByDurability(long unitPrice, float durabilityFactor) {
		if (unitPrice < 1L || durabilityFactor <= 0f) return 0L;
		if (durabilityFactor >= 1f) return unitPrice;
		return Math.max(1L, Math.round(unitPrice * (double) durabilityFactor));
	}
}
