package studio.timeandtime.claimmap;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import studio.timeandtime.claimmap.status.ModrinthUpdater;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ModrinthUpdaterTest {

	private static ClaimMapConfig config() {
		return new ClaimMapConfig(Path.of("unused.properties"));
	}

	@Test
	void disabledUpdaterReturnsEmptyWithoutScanning(@TempDir Path tmp) throws Exception {
		ClaimMapConfig cfg = config();
		cfg.statusModrinthEnabled = false;
		Path mods = tmp.resolve("mods");
		Files.createDirectories(mods);
		Files.writeString(mods.resolve("fake.jar"), "not a real jar");

		ModrinthUpdater updater = new ModrinthUpdater(mods, tmp.resolve("status"), cfg, "26.3", "fabric");
		try {
			JsonObject out = JsonParser.parseString(updater.json(true)).getAsJsonObject();
			assertFalse(out.get("enabled").getAsBoolean());
			assertEquals(0, out.get("total").getAsInt());
			assertEquals(0, out.getAsJsonArray("mods").size());
			assertFalse(out.get("refreshing").getAsBoolean());
		} finally {
			updater.shutdown();
		}
	}

	@Test
	void cachedResultsAreShownWithoutNetwork(@TempDir Path tmp) throws Exception {
		ClaimMapConfig cfg = config();
		cfg.statusModrinthEnabled = true;
		cfg.statusModrinthAutoCheck = false;
		Path status = tmp.resolve("status");
		Files.createDirectories(status);
		long now = System.currentTimeMillis();
		String cache = "{\"checkedAt\":" + now + ",\"gameVersion\":\"26.3\",\"loader\":\"fabric\","
				+ "\"mods\":[{\"file\":\"alpha.jar\",\"sha1\":\"abc\",\"found\":true,\"title\":\"Alpha\","
				+ "\"slug\":\"alpha\",\"projectId\":\"p1\",\"currentVersion\":\"1.0\",\"latestVersion\":\"1.1\","
				+ "\"latestDate\":\"\",\"updateAvailable\":true,\"pageUrl\":\"https://modrinth.com/mod/alpha\","
				+ "\"note\":\"\"}]}";
		Files.writeString(status.resolve("modrinth-cache.json"), cache, StandardCharsets.UTF_8);

		ModrinthUpdater updater = new ModrinthUpdater(tmp.resolve("mods"), status, cfg, "26.3", "fabric");
		try {
			JsonObject out = JsonParser.parseString(updater.json(false)).getAsJsonObject();
			assertEquals(1, out.get("total").getAsInt());
			assertEquals(1, out.get("found").getAsInt());
			assertEquals(1, out.get("updates").getAsInt());
			assertFalse(out.get("refreshing").getAsBoolean(), "auto-check off must not start a refresh");
			JsonObject mod = out.getAsJsonArray("mods").get(0).getAsJsonObject();
			assertEquals("Alpha", mod.get("title").getAsString());
			assertEquals("1.0", mod.get("currentVersion").getAsString());
			assertEquals("1.1", mod.get("latestVersion").getAsString());
		} finally {
			updater.shutdown();
		}
	}

	@Test
	void cacheFromAnotherGameVersionIsTreatedAsStale(@TempDir Path tmp) throws Exception {
		ClaimMapConfig cfg = config();
		cfg.statusModrinthEnabled = true;
		cfg.statusModrinthAutoCheck = false;
		Path status = tmp.resolve("status");
		Files.createDirectories(status);
		String cache = "{\"checkedAt\":123,\"gameVersion\":\"26.2\",\"loader\":\"fabric\",\"mods\":[]}";
		Files.writeString(status.resolve("modrinth-cache.json"), cache, StandardCharsets.UTF_8);

		ModrinthUpdater updater = new ModrinthUpdater(tmp.resolve("mods"), status, cfg, "26.3", "fabric");
		try {
			JsonObject out = JsonParser.parseString(updater.json(false)).getAsJsonObject();
			// checkedAt stays 0 so the next auto-check (when enabled) refreshes it.
			assertEquals(0L, out.get("checkedAt").getAsLong());
		} finally {
			updater.shutdown();
		}
	}
}
