package studio.timeandtime.claimmap;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class HomeManagerTest {

	@Test
	void homesAreSeparatePerDimension(@TempDir Path tmp) {
		HomeManager homes = new HomeManager(tmp.resolve("homes.json"));
		UUID id = UUID.randomUUID();
		assertTrue(homes.setHome(id, HomeManager.DIM_OVERWORLD, "base", null, new Vec3(1, 2, 3), 0f, 0f));
		assertTrue(homes.setHome(id, HomeManager.DIM_NETHER, "base", null, new Vec3(4, 5, 6), 0f, 0f));

		assertEquals(1, homes.homeCount(id, HomeManager.DIM_OVERWORLD));
		assertEquals(1, homes.homeCount(id, HomeManager.DIM_NETHER));
		assertEquals(0, homes.homeCount(id, HomeManager.DIM_END));

		assertEquals(1.0, homes.getHome(id, HomeManager.DIM_OVERWORLD, "base").x);
		assertEquals(4.0, homes.getHome(id, HomeManager.DIM_NETHER, "base").x);

		// Deleting one dimension must not touch another.
		assertTrue(homes.deleteHome(id, HomeManager.DIM_NETHER, "base"));
		assertEquals(0, homes.homeCount(id, HomeManager.DIM_NETHER));
		assertEquals(1, homes.homeCount(id, HomeManager.DIM_OVERWORLD));
	}

	@Test
	void costsMatchDimensionTiers() {
		assertArrayEquals(new long[]{0L, 1000L, 4000L, 8000L, 10000L},
				HomeManager.costsFor(HomeManager.DIM_OVERWORLD));
		assertArrayEquals(new long[]{5000L, 7000L, 10000L, 12000L, 15000L},
				HomeManager.costsFor(HomeManager.DIM_NETHER));
		assertArrayEquals(new long[]{10000L, 12000L, 15000L, 17000L, 20000L},
				HomeManager.costsFor(HomeManager.DIM_END));
	}

	@Test
	void nextHomeCostUsesDimensionTier(@TempDir Path tmp) {
		HomeManager homes = new HomeManager(tmp.resolve("homes.json"));
		UUID id = UUID.randomUUID();
		assertEquals(0L, homes.nextHomeCost(id, HomeManager.DIM_OVERWORLD, null));
		assertEquals(5000L, homes.nextHomeCost(id, HomeManager.DIM_NETHER, null));
		assertEquals(10000L, homes.nextHomeCost(id, HomeManager.DIM_END, null));
	}

	@Test
	void migratesLegacyFlatHomesByWorld(@TempDir Path tmp) throws Exception {
		Path file = tmp.resolve("homes.json");
		UUID id = UUID.randomUUID();
		String legacy = "{\"" + id + "\":{\"base\":{\"name\":\"base\","
				+ "\"world\":\"minecraft:the_nether\",\"x\":1,\"y\":2,\"z\":3,"
				+ "\"yaw\":0,\"pitch\":0,\"createdAt\":1}}}";
		Files.writeString(file, legacy);

		HomeManager homes = new HomeManager(file);
		homes.load();
		assertEquals(1, homes.homeCount(id, HomeManager.DIM_NETHER));
		assertEquals(0, homes.homeCount(id, HomeManager.DIM_OVERWORLD));
		assertNotNull(homes.getHome(id, HomeManager.DIM_NETHER, "base"));
	}
}