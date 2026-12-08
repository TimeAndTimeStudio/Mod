package studio.timeandtime.claimmap;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import studio.timeandtime.claimmap.anticheat.AntiCheatManager;
import studio.timeandtime.claimmap.anticheat.ViolationStore;
import studio.timeandtime.claimmap.antixray.AntiXrayEngine;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AntiCheatAndXrayTest {
	@Test
	void mixHashIsDeterministicAndVaried() {
		int h1 = AntiXrayEngine.mixHash(10, -20, 30);
		int h2 = AntiXrayEngine.mixHash(10, -20, 30);
		int h3 = AntiXrayEngine.mixHash(11, -20, 30);
		assertEquals(h1, h2);
		assertNotEquals(h1, h3);
	}

	@Test
	void distanceToBoxMeasuresExactGap() {
		AABB box = new AABB(0, 0, 0, 1, 2, 1);
		assertEquals(0.0, AntiCheatManager.distanceToBox(new Vec3(0.5, 1.0, 0.5), box), 1e-6);
		assertEquals(3.0, AntiCheatManager.distanceToBox(new Vec3(4.0, 1.0, 0.5), box), 1e-6);
	}

	@Test
	void violationStoreAppendsAndExports(@TempDir Path tempDir) {
		ViolationStore store = new ViolationStore(tempDir, 30);
		long now = System.currentTimeMillis();
		store.append(new ViolationStore.Record(now, "u1", "Tester", "Reach", 10, "cancel", "dist=4.50"));
		var list = store.readRecent(10);
		assertEquals(1, list.size());
		assertEquals("Reach", list.get(0).check());
		assertTrue(store.toJson(10).contains("Tester"));
		assertTrue(store.toCsv(10).contains("dist=4.50"));
	}
}
