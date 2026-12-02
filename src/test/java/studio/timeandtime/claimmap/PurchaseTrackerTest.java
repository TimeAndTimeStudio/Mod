package studio.timeandtime.claimmap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PurchaseTrackerTest {

	@Test
	void recordsReadsBackAndSummarises(@TempDir Path tmp) {
		AtomicLong clock = new AtomicLong(1_000_000L);
		PurchaseTracker tracker = new PurchaseTracker(tmp, clock::get);

		tracker.record(UUID.randomUUID(), "Alice", UUID.randomUUID(), "Bob",
				"minecraft:dirt", "Dirt", 4, 500, "market", "pm_1");
		clock.addAndGet(1_000L);
		tracker.record(UUID.randomUUID(), "Carol", null, "server",
				"minecraft:iron_ingot", "Iron", 2, 900, "shop", "mb_1");

		List<PurchaseTracker.PurchaseRecord> all = tracker.readRange(0, Long.MAX_VALUE, null, null, 100, 1_000);
		assertEquals(2, all.size());
		// Newest first.
		assertEquals("Carol", all.get(0).buyer());
		assertEquals("server", all.get(0).seller());
		assertEquals(900, all.get(0).spent());
		assertEquals(450, all.get(0).unitPrice());
		assertEquals("minecraft:iron_ingot", all.get(0).itemId());

		PurchaseTracker.PurchaseSummary summary = tracker.summary(all);
		assertEquals(2, summary.totalTransactions());
		assertEquals(6, summary.totalItems());
		assertEquals(1_400, summary.totalSpent());

		List<Map<String, Object>> items = tracker.itemStats(all);
		assertEquals("minecraft:iron_ingot", items.get(0).get("itemId"));
		assertEquals(9.0, (Double) items.get(0).get("spent"), 0.001);
		assertEquals(5.0, (Double) items.get(1).get("spent"), 0.001);
	}

	@Test
	void filtersByBuyerAndItem(@TempDir Path tmp) {
		AtomicLong clock = new AtomicLong(2_000_000L);
		PurchaseTracker tracker = new PurchaseTracker(tmp, clock::get);
		tracker.record(UUID.randomUUID(), "Alice", null, "server", "minecraft:dirt", "Dirt", 1, 100, "shop", "a");
		tracker.record(UUID.randomUUID(), "Bob", null, "server", "minecraft:stone", "Stone", 1, 200, "shop", "b");

		assertEquals(1, tracker.readRange(0, Long.MAX_VALUE, "alice", null, 100, 100).size());
		assertEquals(1, tracker.readRange(0, Long.MAX_VALUE, null, "stone", 100, 100).size());
		assertEquals(0, tracker.readRange(0, Long.MAX_VALUE, "carol", null, 100, 100).size());
	}

	@Test
	void survivesReloadAndRescalesOldScale(@TempDir Path tmp) throws Exception {
		AtomicLong clock = new AtomicLong(3_000_000L);
		PurchaseTracker tracker = new PurchaseTracker(tmp, clock::get);
		tracker.record(UUID.randomUUID(), "Alice", null, "server", "minecraft:dirt", "Dirt", 1, 100, "shop", "a");

		// A file written by an older build used scale=1 (whole units).
		Path file = tmp.resolve("purchases.jsonl");
		java.nio.file.Files.writeString(file,
				"{\"id\":\"old\",\"t\":3000000,\"buyer\":\"Old\",\"uuid\":\"\",\"seller\":\"server\","
						+ "\"sellerUuid\":\"\",\"itemId\":\"minecraft:dirt\",\"label\":\"Dirt\",\"count\":1,"
						+ "\"spent\":7,\"unitPrice\":7,\"scale\":1,\"source\":\"shop\",\"ref\":\"x\"}\n",
				java.nio.charset.StandardCharsets.UTF_8,
				java.nio.file.StandardOpenOption.APPEND);

		PurchaseTracker reloaded = new PurchaseTracker(tmp, clock::get);
		List<PurchaseTracker.PurchaseRecord> all = reloaded.readRange(0, Long.MAX_VALUE, "old", null, 10, 100);
		assertEquals(1, all.size());
		assertEquals(700, all.get(0).spent(), "scale=1 value is rescaled to Money.SCALE");
		assertTrue(all.get(0).id().startsWith("old"));
	}
}
