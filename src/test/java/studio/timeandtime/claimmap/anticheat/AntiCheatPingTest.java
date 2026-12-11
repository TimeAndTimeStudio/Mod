package studio.timeandtime.claimmap.anticheat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Ping-aware tolerances: zero at zero latency, capped at a sane maximum, and
 * never decreasing as latency grows.
 */
class AntiCheatPingTest {
	@Test
	void allowancesAreZeroWithoutLatency() {
		assertEquals(0.0, AntiCheatManager.reachAllowance(0), 1e-9);
		assertEquals(0.0, AntiCheatManager.reachBreakAllowance(0), 1e-9);
		assertEquals(0.0, AntiCheatManager.speedAllowance(0), 1e-9);
		assertEquals(0.0, AntiCheatManager.vclipAllowance(0), 1e-9);
		assertEquals(0, AntiCheatManager.flyAirAllowance(0));
	}

	@Test
	void allowancesAreCapped() {
		assertEquals(1.0, AntiCheatManager.reachAllowance(1000), 1e-9);
		assertEquals(1.5, AntiCheatManager.reachBreakAllowance(1000), 1e-9);
		assertEquals(0.5, AntiCheatManager.speedAllowance(1000), 1e-9);
		assertEquals(0.8, AntiCheatManager.vclipAllowance(1000), 1e-9);
		assertEquals(10, AntiCheatManager.flyAirAllowance(1000));
		// Nothing may grow further once the cap is reached.
		assertEquals(1.0, AntiCheatManager.reachAllowance(5000), 1e-9);
	}

	@Test
	void allowancesNeverDecreaseWithLatency() {
		for (int ping = 0; ping < 1200; ping += 20) {
			assertTrue(AntiCheatManager.reachAllowance(ping) <= AntiCheatManager.reachAllowance(ping + 20));
			assertTrue(AntiCheatManager.reachBreakAllowance(ping) <= AntiCheatManager.reachBreakAllowance(ping + 20));
			assertTrue(AntiCheatManager.speedAllowance(ping) <= AntiCheatManager.speedAllowance(ping + 20));
			assertTrue(AntiCheatManager.vclipAllowance(ping) <= AntiCheatManager.vclipAllowance(ping + 20));
		}
	}
}
