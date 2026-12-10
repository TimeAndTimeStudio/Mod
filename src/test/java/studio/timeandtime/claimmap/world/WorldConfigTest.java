package studio.timeandtime.claimmap.world;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldConfigTest {

	@Test
	void findWorldClosesNetherAndEndByDefault(@TempDir Path tmp) {
		WorldConfig cfg = WorldConfig.load(tmp, "find");
		assertFalse(cfg.netherEnabled());
		assertFalse(cfg.endEnabled());
	}

	@Test
	void everyWorldClosesNetherAndEndByDefault(@TempDir Path tmp) {
		WorldConfig cfg = WorldConfig.load(tmp, "resource");
		assertFalse(cfg.netherEnabled());
		assertFalse(cfg.endEnabled());
	}

	@Test
	void worldJsonCanCloseOrReopenADimension(@TempDir Path tmp) throws Exception {
		Files.writeString(tmp.resolve("world.json"), "{ \"nether\": true, \"the_end\": false }");
		WorldConfig cfg = WorldConfig.load(tmp, "find");
		assertTrue(cfg.netherEnabled(), "nether=true in world.json should reopen the Nether");
		assertFalse(cfg.endEnabled(), "the_end=false should keep The End closed");
	}

	@Test
	void missingConfigKeepsSpawnDefaults(@TempDir Path tmp) {
		WorldConfig cfg = WorldConfig.load(tmp, "resource");
		assertTrue(cfg.randomSpawn());
	}
}
