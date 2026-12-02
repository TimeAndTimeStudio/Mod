package studio.timeandtime.claimmap;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerWarehouseTest {
	@TempDir
	Path tmp;

	private final long[] clock = {1_000_000L};
	private ClaimMapConfig cfg;
	private ServerWarehouse warehouse;

	@BeforeEach
	void setUp() {
		cfg = new ClaimMapConfig(tmp.resolve("claimmap.properties"));
		cfg.warehouseAggregatePlain = true;
		cfg.warehouseShardMaxEntries = 100_000;
		warehouse = new ServerWarehouse(tmp.resolve("market"), cfg, () -> clock[0]);
	}

	@Test
	void depositsAggregatePlainItemsPerItemId() {
		warehouse.depositStack(null, "minecraft:stone", 64, "หิน", "inventory", "alice");
		clock[0] += 1000;
		warehouse.depositStack(null, "minecraft:stone", 32, "หิน", "chest_gui", "bob");
		warehouse.depositStack(null, "minecraft:dirt", 5, "ดิน", "inventory", "alice");

		assertEquals(96, warehouse.totalsByItem().get("minecraft:stone"));
		assertEquals(5, warehouse.totalsByItem().get("minecraft:dirt"));
		assertEquals(101, warehouse.totalItems());
		// one aggregated row for stone
		assertEquals(1, warehouse.all().stream().filter(r -> r.itemId().equals("minecraft:stone")).count());
	}

	@Test
	void nonPlainItemsKeepSeparateRows() {
		String enchantedA = "{\"components\":{\"minecraft:enchantments\":1}}";
		String enchantedB = "{\"components\":{\"minecraft:enchantments\":2}}";
		warehouse.depositStack(enchantedA, "minecraft:diamond_sword", 1, "ดาบ A", "inventory", "alice");
		warehouse.depositStack(enchantedB, "minecraft:diamond_sword", 1, "ดาบ B", "inventory", "alice");
		warehouse.depositStack(null, "minecraft:diamond_sword", 2, "ดาบธรรมดา", "inventory", "alice");

		assertEquals(3, warehouse.all().size());
		assertEquals(4, warehouse.totalsByItem().get("minecraft:diamond_sword"));
	}

	@Test
	void reserveAndReleaseMoveStock() {
		warehouse.depositStack(null, "minecraft:stone", 100, "หิน", "inventory", "alice");

		assertFalse(warehouse.reserve("minecraft:stone", 101, "listing-1", "sell"), "should refuse when short");
		assertEquals(100, warehouse.totalItems(), "failed reserve must change nothing");

		assertTrue(warehouse.reserve("minecraft:stone", 40, "listing-1", "sell"));
		assertEquals(60, warehouse.totalItems());
		assertEquals(60, warehouse.totalsByItem().get("minecraft:stone"));

		warehouse.release("listing-1");
		assertEquals(100, warehouse.totalItems());

		// releasing an unknown ref is a no-op
		warehouse.release("does-not-exist");
		assertEquals(100, warehouse.totalItems());
	}

	@Test
	void shardRollsOverAtConfiguredEntryLimit() throws Exception {
		cfg.warehouseShardMaxEntries = 1_000; // clamped minimum: 1 entry per shard not possible
		warehouse = new ServerWarehouse(tmp.resolve("market"), cfg, () -> clock[0]);
		for (int i = 0; i < 1_001; i++) {
			warehouse.depositStack(null, "minecraft:stone", 1, "หิน", "inventory", "alice");
			clock[0] += 1000;
		}
		try (Stream<Path> s = Files.list(tmp.resolve("market"))) {
			List<Path> shards = s.filter(p -> p.getFileName().toString().startsWith("warehouse-")).sorted().toList();
			assertEquals(2, shards.size(), "1001 events with a 1000-entry cap spill into a second shard");
		}
		assertEquals(2, warehouse.shards());
		assertEquals(1_001, warehouse.totalItems());

		ServerWarehouse reloaded = new ServerWarehouse(tmp.resolve("market"), cfg, () -> clock[0]);
		assertEquals(1_001, reloaded.totalItems(), "all shards must be read back");
	}

	@Test
	void reloadRebuildsStockFromShards() {
		warehouse.depositStack(null, "minecraft:stone", 64, "หิน", "inventory", "alice");
		warehouse.depositStack(null, "minecraft:dirt", 7, "ดิน", "chest_gui", "bob");
		warehouse.reserve("minecraft:stone", 4, "listing-9", "auction");

		ServerWarehouse reloaded = new ServerWarehouse(tmp.resolve("market"), cfg, () -> clock[0]);
		assertEquals(67, reloaded.totalItems());
		assertEquals(60, reloaded.totalsByItem().get("minecraft:stone"));
		assertEquals(7, reloaded.totalsByItem().get("minecraft:dirt"));

		reloaded.release("listing-9");
		assertEquals(71, reloaded.totalItems());

		ServerWarehouse afterRelease = new ServerWarehouse(tmp.resolve("market"), cfg, () -> clock[0]);
		assertEquals(71, afterRelease.totalItems(), "RELEASE line must survive reload");
	}

	@Test
	void rowLookupAndSummaryAreConsistent() {
		warehouse.depositStack(null, "minecraft:stone", 64, "หิน", "inventory", "alice");
		warehouse.depositStack(null, "minecraft:dirt", 3, "ดิน", "inventory", "alice");

		ServerWarehouse.Summary summary = warehouse.summary();
		assertEquals(67, summary.totalItems());
		assertEquals(2, summary.distinctItems());
		assertEquals(1, summary.shards());

		assertNotNull(warehouse.find("minecraft:stone"));
		assertNull(warehouse.find("minecraft:missing"));
	}

	@Test
	void emptyWarehouseReadsCleanly() {
		assertEquals(0, warehouse.totalItems());
		assertEquals(0, warehouse.summary().distinctItems());
		assertTrue(warehouse.all().isEmpty());
		assertTrue(warehouse.totalsByItem().isEmpty());
		Map<String, Long> totals = warehouse.totalsByItem();
		assertNotNull(totals);
	}
}
