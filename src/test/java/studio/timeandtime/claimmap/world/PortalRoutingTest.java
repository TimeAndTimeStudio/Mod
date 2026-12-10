package studio.timeandtime.claimmap.world;

import net.minecraft.SharedConstants;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The portal routing table: main world stays vanilla, every managed world gets
 * its own {@code timesmp:<name>_nether} / {@code timesmp:<name>_end} pair.
 */
class PortalRoutingTest {

	@BeforeEach
	void setUp() {
		SharedConstants.tryDetectVersion();
		Bootstrap.bootStrap();
	}

	@Test
	void customKeysAreBuiltFromTheWorldName() {
		assertEquals("timesmp:find", PortalRouting.overworldKey("find").identifier().toString());
		assertEquals("timesmp:find_nether", PortalRouting.netherKey("find").identifier().toString());
		assertEquals("timesmp:find_end", PortalRouting.endKey("find").identifier().toString());
	}

	@Test
	void managedOverworldGoesToItsOwnNetherAndEnd() {
		ResourceKey<Level> overworld = PortalRouting.overworldKey("find");
		assertEquals(PortalRouting.netherKey("find"), PortalRouting.netherDestination(overworld));
		assertEquals(PortalRouting.endKey("find"), PortalRouting.endDestination(overworld));
	}

	@Test
	void ownNetherAndEndReturnToTheSameWorld() {
		assertEquals(PortalRouting.overworldKey("find"),
				PortalRouting.netherDestination(PortalRouting.netherKey("find")));
		assertEquals(PortalRouting.overworldKey("find"),
				PortalRouting.endDestination(PortalRouting.endKey("find")));
	}

	@Test
	void mainWorldStaysVanilla() {
		assertNull(PortalRouting.netherDestination(Level.OVERWORLD));
		assertNull(PortalRouting.netherDestination(Level.NETHER));
		assertNull(PortalRouting.endDestination(Level.OVERWORLD));
		assertNull(PortalRouting.endDestination(Level.END));
	}

	@Test
	void worldsAreIsolatedFromEachOther() {
		assertFalse(PortalRouting.netherKey("find").equals(PortalRouting.netherKey("resource")));
		assertFalse(PortalRouting.endKey("find").equals(PortalRouting.endKey("resource")));
	}

	@Test
	void customKeyClassification() {
		assertTrue(PortalRouting.isCustomOverworld(PortalRouting.overworldKey("find")));
		assertTrue(PortalRouting.isCustomNether(PortalRouting.netherKey("find")));
		assertTrue(PortalRouting.isCustomEnd(PortalRouting.endKey("find")));
		assertFalse(PortalRouting.isCustomOverworld(Level.OVERWORLD));

		assertTrue(PortalRouting.isNetherDimension(Level.NETHER));
		assertTrue(PortalRouting.isNetherDimension(PortalRouting.netherKey("find")));
		assertFalse(PortalRouting.isNetherDimension(PortalRouting.endKey("find")));

		assertTrue(PortalRouting.isEndDimension(Level.END));
		assertTrue(PortalRouting.isEndDimension(PortalRouting.endKey("find")));
		assertFalse(PortalRouting.isEndDimension(PortalRouting.netherKey("find")));
	}

	@Test
	void worldNameIsExtractedFromEveryCustomKey() {
		assertEquals("find", PortalRouting.worldName(PortalRouting.overworldKey("find")));
		assertEquals("find", PortalRouting.worldName(PortalRouting.netherKey("find")));
		assertEquals("find", PortalRouting.worldName(PortalRouting.endKey("find")));
	}
}
