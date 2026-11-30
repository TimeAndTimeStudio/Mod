package studio.timeandtime.claimmap;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MoneyTest {

	@Test
	void formatsTwoDecimalsWithGrouping() {
		assertEquals("0.00", Money.format(0));
		assertEquals("0.01", Money.format(1));
		assertEquals("0.05", Money.format(5));
		assertEquals("1.00", Money.format(100));
		assertEquals("12.34", Money.format(1_234));
		assertEquals("1,234.56", Money.format(123_456));
		assertEquals("1,000,000.00", Money.format(100_000_000));
		assertEquals("-0.50", Money.format(-50));
	}

	@Test
	void formatsWithCurrencyName() {
		assertEquals("12.34 eria", Money.format(1_234, "eria"));
		assertEquals("12.34", Money.format(1_234, ""));
	}

	@Test
	void parsesWholeAndDecimalAmounts() {
		assertEquals(1_200, Money.parse("12"));
		assertEquals(1_230, Money.parse("12.3"));
		assertEquals(1_234, Money.parse("12.34"));
		assertEquals(123_456, Money.parse("1,234.56"));
		assertEquals(1_234, Money.parse(" 12.34 "));
	}

	@Test
	void rejectsNegativeAndOverPreciseInput() {
		assertNull(Money.parseOrNull("-1"));
		assertNull(Money.parseOrNull("1.234"));
		assertNull(Money.parseOrNull("abc"));
		assertNull(Money.parseOrNull(""));
		assertThrows(IllegalArgumentException.class, () -> Money.parse("1.234"));
	}

	@Test
	void percentHelpersUseTheDocumentedRounding() {
		// 5% of 1.00 eria is exactly 0.05 eria, not zero.
		assertEquals(5, Money.percentFloor(Money.fromEria(1), 5));
		assertEquals(0, Money.percentFloor(1, 5));
		// Minimum bid increments round up to the next 0.01.
		assertEquals(5, Money.percentCeil(Money.fromEria(1), 5));
		assertEquals(1, Money.percentCeil(1, 5));
	}
}
