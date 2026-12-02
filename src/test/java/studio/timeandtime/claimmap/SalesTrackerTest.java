package studio.timeandtime.claimmap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SalesTrackerTest {

	@Test
	void aggregatesItemsPerPlayerAndSortsByItemCount(@TempDir Path tmp) {
		AtomicLong clock = new AtomicLong(1_000_000L);
		SalesTracker tracker = new SalesTracker(tmp, clock::get);
		UUID alice = UUID.randomUUID();
		UUID bob = UUID.randomUUID();

		tracker.record(alice, "Alice", "minecraft:dirt", "Dirt", 3, 300, 100, "shop");
		clock.addAndGet(1_000L);
		tracker.record(alice, "Alice", "minecraft:stone", "Stone", 2, 500, 250, "market");
		tracker.record(bob, "Bob", "minecraft:dirt", "Dirt", 10, 1_000, 100, "shop");

		List<SalesTracker.PlayerTotal> totals = tracker.playerTotals();
		assertEquals(2, totals.size());
		assertEquals("Bob", totals.get(0).name());
		assertEquals(10, totals.get(0).items());
		assertEquals(1_000, totals.get(0).coins());
		assertEquals("Alice", totals.get(1).name());
		assertEquals(5, totals.get(1).items(), "ranking uses pieces, not coins");
		assertEquals(800, totals.get(1).coins());
		assertEquals(2, totals.get(1).transactions());

		tracker.flushTotals();
		assertTrue(Files.isRegularFile(tmp.resolve("sales-totals.json")));
	}

	@Test
	void rebuildsTotalsFromLogWhenSummaryIsMissing(@TempDir Path tmp) throws Exception {
		AtomicLong clock = new AtomicLong(2_000_000L);
		UUID alice = UUID.randomUUID();
		SalesTracker first = new SalesTracker(tmp, clock::get);
		first.record(alice, "Alice", "minecraft:dirt", "Dirt", 4, 400, 100, "shop");
		// The debounced summary has not been written yet; the reload must rebuild.
		Files.deleteIfExists(tmp.resolve("sales-totals.json"));

		SalesTracker reloaded = new SalesTracker(tmp, clock::get);
		List<SalesTracker.PlayerTotal> totals = reloaded.playerTotals();
		assertEquals(1, totals.size());
		assertEquals("Alice", totals.get(0).name());
		assertEquals(4, totals.get(0).items());
		assertEquals(400, totals.get(0).coins());
		assertEquals(1, totals.get(0).transactions());
		assertTrue(Files.isRegularFile(tmp.resolve("sales-totals.json")),
				"rebuild writes a fresh summary file");
	}

	@Test
	void rebuildsWhenSummaryScaleDoesNotMatch(@TempDir Path tmp) throws Exception {
		AtomicLong clock = new AtomicLong(3_000_000L);
		UUID alice = UUID.randomUUID();
		SalesTracker tracker = new SalesTracker(tmp, clock::get);
		tracker.record(alice, "Alice", "minecraft:dirt", "Dirt", 2, 250, 125, "shop");
		Files.writeString(tmp.resolve("sales-totals.json"),
				"{\"scale\":1,\"players\":{}}", StandardCharsets.UTF_8);

		SalesTracker reloaded = new SalesTracker(tmp, clock::get);
		List<SalesTracker.PlayerTotal> totals = reloaded.playerTotals();
		assertEquals(1, totals.size());
		assertEquals(2, totals.get(0).items());
		assertEquals(250, totals.get(0).coins());
	}
}
