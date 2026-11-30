package studio.timeandtime.claimmap;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;

/**
 * Money in <em>minor units</em>: the whole economy stores {@code long} values
 * where {@code 100} units = {@code 1} eria (two decimal places).
 *
 * <p>Keeping integers internal means every balance, ledger row and JSON value
 * stays exact; only input and display cross the decimal boundary.
 *
 * <p>Rules used across the market:
 * <ul>
 *   <li>fees and sale payouts round <b>down</b> to the nearest 0.01</li>
 *   <li>minimum bids / amounts that must be paid round <b>up</b> to 0.01</li>
 *   <li>display always uses two decimals and thousands separators</li>
 * </ul>
 */
public final class Money {
	/** Minor units per eria: 1.00 eria == 100 units. */
	public static final int SCALE = 100;

	/** Largest single transaction, expressed in minor units (1,000,000,000,000 eria). */
	public static final long MAX_MONEY = 1_000_000_000_000L * SCALE;

	/** Largest account balance, expressed in minor units (1,000,000,000,000,000 eria). */
	public static final long MAX_BALANCE = 1_000_000_000_000_000L * SCALE;

	/** Largest value in whole eria (used by price tables that are authored in eria). */
	public static final long MAX_WHOLE = MAX_MONEY / SCALE;

	private Money() {
	}

	/** Converts whole eria to minor units. */
	public static long fromEria(long eria) {
		return Math.multiplyExact(eria, (long) SCALE);
	}

	/** Converts an eria amount (possibly fractional) to minor units, rounding half up. */
	public static long fromEria(double eria) {
		return Math.round(eria * SCALE);
	}

	/** Converts minor units to a fractional eria value (for charts/history only). */
	public static double toEria(long units) {
		return units / (double) SCALE;
	}

	/** Whole-erias part of an amount, truncated. */
	public static long wholePart(long units) {
		return units / SCALE;
	}

	/** {@code floor(units * percent / 100)} without overflow. */
	public static long percentFloor(long units, int percent) {
		try {
			long raw = Math.multiplyExact(units, (long) percent);
			return raw / 100L;
		} catch (ArithmeticException e) {
			return Long.MAX_VALUE;
		}
	}

	/** {@code ceil(units * percent / 100)} without overflow, at least 1 when units > 0. */
	public static long percentCeil(long units, int percent) {
		long floorHalf;
		long remainder;
		try {
			long raw = Math.multiplyExact(units, (long) percent);
			floorHalf = raw / 100L;
			remainder = raw % 100L;
		} catch (ArithmeticException e) {
			return Long.MAX_VALUE;
		}
		long out = floorHalf + (remainder == 0 ? 0 : 1);
		return units > 0 ? Math.max(1L, out) : out;
	}

	/** Display form with exactly two decimals and thousands separators, e.g. {@code 1,234.56}. */
	public static String format(long units) {
		boolean negative = units < 0;
		String digits = BigInteger.valueOf(units).abs().toString();
		while (digits.length() < 3) digits = "0" + digits;
		String whole = digits.substring(0, digits.length() - 2);
		String frac = digits.substring(digits.length() - 2);
		StringBuilder grouped = new StringBuilder();
		int lead = whole.length() % 3;
		if (lead == 0) lead = 3;
		grouped.append(whole, 0, lead);
		for (int i = lead; i < whole.length(); i += 3) {
			grouped.append(',').append(whole, i, i + 3);
		}
		if (negative) grouped.insert(0, '-');
		return grouped + "." + frac;
	}

	/** {@link #format(long)} plus the currency name. */
	public static String format(long units, String currency) {
		return currency == null || currency.isBlank() ? format(units) : format(units) + " " + currency;
	}

	/**
	 * Parses a user-entered amount such as {@code 12}, {@code 12.3},
	 * {@code 12.34} or {@code 1,234.56} into minor units.
	 *
	 * @throws IllegalArgumentException when the text is not a non-negative amount
	 *                                  with at most two decimals
	 */
	public static long parse(String text) {
		if (text == null) throw new IllegalArgumentException("empty amount");
		String s = text.trim().replace(",", "").replace("_", "");
		if (s.isEmpty()) throw new IllegalArgumentException("empty amount");
		try {
			BigDecimal value = new BigDecimal(s);
			if (value.signum() < 0) throw new IllegalArgumentException("negative amount");
			return value.movePointRight(2)
					.setScale(0, RoundingMode.UNNECESSARY)
					.longValueExact();
		} catch (NumberFormatException | ArithmeticException e) {
			throw new IllegalArgumentException("invalid amount: " + text, e);
		}
	}

	/** Like {@link #parse(String)} but returns {@code null} instead of throwing. */
	public static Long parseOrNull(String text) {
		try {
			return parse(text);
		} catch (IllegalArgumentException e) {
			return null;
		}
	}
}
