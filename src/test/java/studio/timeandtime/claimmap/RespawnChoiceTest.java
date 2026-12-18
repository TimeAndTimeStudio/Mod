package studio.timeandtime.claimmap;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** เลือกจุดเกิด: เตียงก่อน ไม่มีเตียงจึงสุ่มในโลกหลัก และ Lobby เป็นทางสุดท้าย */
class RespawnChoiceTest {

	@Test
	void bedWins() {
		assertEquals(RespawnChoice.Kind.BED,
				RespawnChoice.decide(true, false, true));
	}

	@Test
	void missingBedFallsBackToRandomMainWorldSpawn() {
		assertEquals(RespawnChoice.Kind.RANDOM_MAIN_WORLD,
				RespawnChoice.decide(true, true, true));
	}

	@Test
	void noBedAtAllAlsoSpawnsRandomInMainWorld() {
		assertEquals(RespawnChoice.Kind.RANDOM_MAIN_WORLD,
				RespawnChoice.decide(false, false, true));
	}

	@Test
	void lobbyOnlyServerStillUsesLobby() {
		assertEquals(RespawnChoice.Kind.LOBBY,
				RespawnChoice.decide(false, false, false));
		assertEquals(RespawnChoice.Kind.LOBBY,
				RespawnChoice.decide(true, true, false));
	}

	@Test
	void onlyLobbyIsNotInTheMainWorld() {
		assertTrue(RespawnChoice.staysInMainWorld(RespawnChoice.Kind.BED));
		assertTrue(RespawnChoice.staysInMainWorld(RespawnChoice.Kind.RANDOM_MAIN_WORLD));
		assertFalse(RespawnChoice.staysInMainWorld(RespawnChoice.Kind.LOBBY));
	}
}
