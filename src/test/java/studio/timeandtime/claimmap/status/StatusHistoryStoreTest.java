package studio.timeandtime.claimmap.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StatusHistoryStoreTest {
	@TempDir
	Path tmp;

	private static StatusSnapshot snapshot(long ts) {
		StatusSnapshot.ServerInfo server = new StatusSnapshot.ServerInfo(
				3600, 19.98, 8.4, 12.6, 1, 1500, 2048, 4096, 220, 3100, 42.5, 7, 123);
		StatusSnapshot.HostInfo host = new StatusSnapshot.HostInfo(
				"Test CPU", 4, "Linux", "25", 17.5, 0.8, 0.7, 0.6, 43.0,
				4200, 8192, 15.5, 108.5, 90000);
		StatusSnapshot.PowerInfo power = new StatusSnapshot.PowerInfo(
				55.5, 14.6, 22.0, 0.85, "Idle", 4.0, "บาท");
		List<StatusSnapshot.WorldUsage> worlds = List.of(
				new StatusSnapshot.WorldUsage("main", "main", 1, 6.28, 11.0, 188, 59));
		StatusSnapshot.PlayerInfo steve = new StatusSnapshot.PlayerInfo(
				"Steve", "main", "minecraft:overworld",
				new StatusSnapshot.AreaInfo("area-1", "Alex", 3),
				"plains", 20.0, 18, 4.5, 30, 45, "survival", 600, 12,
				"mining", new StatusSnapshot.ActionInfo("block_break", "stone", 5),
				List.of(new StatusSnapshot.ActionInfo("block_break", "stone", 5)));
		return new StatusSnapshot(ts, server, host, power, List.of(), List.of(), worlds, List.of(steve));
	}

	@Test
	void historyCsvStoresEveryMetricAndWorldColumn() {
		StatusHistoryStore store = new StatusHistoryStore(tmp, 30, 60);
		store.append(snapshot(System.currentTimeMillis()));

		String csv = store.historyCsv("30d", null);
		String header = csv.lines().findFirst().orElse("");
		for (String column : List.of("gc_count", "gc_time_ms", "cpu_watts", "platform_watts",
				"psu_efficiency", "load15", "disk_total_gb", "host_uptime_sec",
				"world_main_players", "world_main_entities")) {
			assertTrue(header.contains(column), "missing column " + column);
		}
		String row = csv.lines().skip(1).findFirst().orElse("");
		assertTrue(row.contains("19.98"), "tps not stored: " + row);
		assertTrue(row.contains("42.5"), "process cpu not stored: " + row);
		assertTrue(row.contains("0.85"), "psu efficiency not stored: " + row);
		assertTrue(row.contains("188"), "world chunks not stored: " + row);
	}

	@Test
	void playersCsvKeepsPerPlayerHistory() {
		StatusHistoryStore store = new StatusHistoryStore(tmp, 30, 60);
		store.append(snapshot(System.currentTimeMillis()));

		String csv = store.playersCsv("30d", null);
		String header = csv.lines().findFirst().orElse("");
		for (String column : List.of("player", "world", "world_id", "area", "claim_owner",
				"claim_members", "biome", "health", "food", "saturation", "xp_level",
				"ping_ms", "game_mode", "online_sec", "afk_sec", "doing",
				"last_action_type", "last_action_detail", "last_action_ago_sec")) {
			assertTrue(header.contains(column), "missing column " + column);
		}
		String row = csv.lines().skip(1).findFirst().orElse("");
		assertTrue(row.contains("Steve"), "player not stored: " + row);
		assertTrue(row.contains("area-1"), "claim area not stored: " + row);
		assertTrue(row.contains("plains"), "biome not stored: " + row);
		assertTrue(row.contains("block_break"), "last action not stored: " + row);
	}

	@Test
	void historyJsonExposesAllSeries() {
		StatusHistoryStore store = new StatusHistoryStore(tmp, 30, 60);
		store.append(snapshot(System.currentTimeMillis()));

		String json = store.historyJson("30d", null);
		for (String key : List.of("gcCount", "cpuWatts", "platformWatts", "systemCpuPercent",
				"load15", "ramTotalMb", "diskTotalGb", "worlds")) {
			assertTrue(json.contains("\"" + key + "\""), "missing series " + key);
		}
	}

	@Test
	void purgeRemovesFilesOlderThanThirtyDays() throws IOException {
		LocalDate today = LocalDate.now();
		Path old = tmp.resolve("history-" + today.minusDays(31) + ".jsonl");
		Path recent = tmp.resolve("history-" + today.minusDays(10) + ".jsonl");
		Files.writeString(old, "{\"ts\":1}\n", StandardCharsets.UTF_8);
		Files.writeString(recent, "{\"ts\":2}\n", StandardCharsets.UTF_8);

		new StatusHistoryStore(tmp, 30, 60);

		assertFalse(Files.exists(old), "31-day-old file should be purged");
		assertTrue(Files.exists(recent), "10-day-old file should be kept");
	}
}