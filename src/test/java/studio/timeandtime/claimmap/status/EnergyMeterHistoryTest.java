package studio.timeandtime.claimmap.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Daily energy history: retention purge + CSV/JSON export. */
class EnergyMeterHistoryTest {
	@TempDir
	Path tmp;

	@Test
	void purgesRowsOlderThanRetention() throws IOException {
		LocalDate today = LocalDate.now();
		Files.writeString(tmp.resolve("energy-history.jsonl"),
				"{\"day\":\"" + today.minusDays(31) + "\",\"kwh\":5.5}\n"
						+ "{\"day\":\"" + today.minusDays(1) + "\",\"kwh\":2.25}\n",
				StandardCharsets.UTF_8);

		EnergyMeter meter = new EnergyMeter(tmp, 30);

		List<EnergyMeter.Row> rows = meter.history();
		assertEquals(1, rows.size(), "31-day-old row should be purged");
		assertEquals(today.minusDays(1).toString(), rows.get(0).day());
	}

	@Test
	void csvAndJsonExposeTheKeptRows() throws IOException {
		LocalDate today = LocalDate.now();
		Files.writeString(tmp.resolve("energy-history.jsonl"),
				"{\"day\":\"" + today.minusDays(2) + "\",\"kwh\":1.5}\n"
						+ "{\"day\":\"" + today.minusDays(1) + "\",\"kwh\":3.25}\n",
				StandardCharsets.UTF_8);

		EnergyMeter meter = new EnergyMeter(tmp, 30);

		String json = meter.historyJson();
		assertTrue(json.contains("\"kwh\":1.5"), json);
		assertTrue(json.contains("\"kwh\":3.25"), json);

		String csv = meter.historyCsv(4.0, "บาท");
		assertTrue(csv.startsWith("day,kwh,cost,บาท"), csv);
		assertTrue(csv.contains(today.minusDays(2).toString()), csv);
		// 1.5 kWh * 4.0 = 6.00
		assertTrue(csv.contains("6.00"), csv);
	}

	@Test
	void missingHistoryFileIsNotAnError() {
		EnergyMeter meter = new EnergyMeter(tmp, 30);
		assertTrue(meter.history().isEmpty());
		assertTrue(meter.historyJson().isEmpty() || meter.historyJson().equals("[]"));
		assertFalse(meter.historyCsv(1.0, "x").isBlank());
	}

	@Test
	void externalSamplerTakesOverWhileItsHeartbeatIsFresh() throws IOException {
		LocalDate today = LocalDate.now();
		long now = System.currentTimeMillis();
		Files.writeString(tmp.resolve("host-energy.json"),
				"{\"day\":\"" + today + "\",\"month\":\"" + YearMonth.now()
						+ "\",\"dayKwh\":7.5,\"monthKwh\":22.0,\"startMs\":123,"
						+ "\"sampleMs\":" + now + "}\n", StandardCharsets.UTF_8);
		Files.writeString(tmp.resolve("host-energy-history.jsonl"),
				"{\"day\":\"" + today.minusDays(1) + "\",\"kwh\":3.0}\n", StandardCharsets.UTF_8);

		EnergyMeter meter = new EnergyMeter(tmp, 30);

		assertTrue(meter.externalActive(), "fresh heartbeat should be active");
		assertEquals(7.5, meter.dayKwh(), 1e-9);
		assertEquals(22.0, meter.monthKwh(), 1e-9);
		assertEquals(123L, meter.startMs());
		assertTrue(meter.historyJson().contains("\"kwh\":3.0"), meter.historyJson());
		// The mod must not write its own totals while the sampler owns them.
		meter.update(500.0, now);
		assertFalse(Files.exists(tmp.resolve("energy.json")),
				"the mod must not double-write energy.json under an active sampler");
	}

	@Test
	void staleSamplerHeartbeatFallsBackToTheOwnMeter() throws IOException {
		Files.writeString(tmp.resolve("host-energy.json"),
				"{\"day\":\"x\",\"month\":\"x\",\"dayKwh\":9.9,\"monthKwh\":9.9,\"startMs\":1,"
						+ "\"sampleMs\":1}\n", StandardCharsets.UTF_8);

		EnergyMeter meter = new EnergyMeter(tmp, 30);

		assertFalse(meter.externalActive(), "an old heartbeat should be inactive");
		assertEquals(0.0, meter.dayKwh(), 1e-9);
	}
}
