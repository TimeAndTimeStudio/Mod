package studio.timeandtime.claimmap;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import studio.timeandtime.claimmap.status.ModUpdateService;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModUpdateServiceTest {

	private static ClaimMapConfig config(Path source) {
		ClaimMapConfig cfg = new ClaimMapConfig(Path.of("unused.properties"));
		cfg.statusModUpdateEnabled = true;
		cfg.statusModUpdateUrl = "file:" + source.toAbsolutePath();
		return cfg;
	}

	private static void writeJar(Path file) throws Exception {
		try (OutputStream out = Files.newOutputStream(file);
		     ZipOutputStream zip = new ZipOutputStream(out)) {
			zip.putNextEntry(new ZipEntry("fabric.mod.json"));
			zip.write("{\"schemaVersion\":1,\"id\":\"timesmp\",\"version\":\"test\"}"
					.getBytes(StandardCharsets.UTF_8));
			zip.closeEntry();
			zip.putNextEntry(new ZipEntry("payload.bin"));
			byte[] payload = new byte[16_000];
			new java.util.Random(42).nextBytes(payload);
			zip.write(payload);
			zip.closeEntry();
		}
	}

	@Test
	void wrongConfirmationIsRejected(@TempDir Path tmp) throws Exception {
		Path mods = tmp.resolve("mods");
		Files.createDirectories(mods);
		Path source = tmp.resolve("new.jar");
		writeJar(source);
		ModUpdateService service = new ModUpdateService(config(source), mods);

		ModUpdateService.Reply reply = service.handle("{\"confirm\":\"nope\"}");

		assertEquals(400, reply.status());
		assertFalse(Files.exists(mods.resolve("timesmp.jar")));
	}

	@Test
	void disabledUpdaterIsRejected(@TempDir Path tmp) throws Exception {
		Path mods = tmp.resolve("mods");
		Files.createDirectories(mods);
		Path source = tmp.resolve("new.jar");
		writeJar(source);
		ClaimMapConfig cfg = config(source);
		cfg.statusModUpdateEnabled = false;
		ModUpdateService service = new ModUpdateService(cfg, mods);

		assertEquals(403, service.handle("{\"confirm\":\"update\"}").status());
		assertFalse(Files.exists(mods.resolve("timesmp.jar")));
	}

	@Test
	void nonJarSourceIsRejected(@TempDir Path tmp) throws Exception {
		Path mods = tmp.resolve("mods");
		Files.createDirectories(mods);
		Path source = tmp.resolve("not-a-jar.jar");
		Files.write(source, new byte[12_000]);
		ModUpdateService service = new ModUpdateService(config(source), mods);

		ModUpdateService.Reply reply = service.handle("{\"confirm\":\"update\"}");

		assertEquals(502, reply.status());
		assertFalse(Files.exists(mods.resolve("timesmp.jar")));
	}

	@Test
	void validJarReplacesTargetAndKeepsBackup(@TempDir Path tmp) throws Exception {
		Path mods = tmp.resolve("mods");
		Files.createDirectories(mods);
		Path target = mods.resolve("timesmp.jar");
		Files.writeString(target, "old-jar");
		Path source = tmp.resolve("new.jar");
		writeJar(source);
		ModUpdateService service = new ModUpdateService(config(source), mods);

		ModUpdateService.Reply reply = service.handle("{\"confirm\":\"update\"}");

		assertEquals(200, reply.status(), reply.json());
		JsonObject json = JsonParser.parseString(reply.json()).getAsJsonObject();
		assertTrue(json.get("ok").getAsBoolean());
		assertFalse(json.has("stopping"));
		assertEquals(Files.size(source), Files.size(target));
		try (Stream<Path> files = Files.list(mods)) {
			assertTrue(files.anyMatch(p -> p.getFileName().toString().startsWith("timesmp.jar.bak-update-")));
		}
	}

	@Test
	void repeatedUpdateIsAllowed(@TempDir Path tmp) throws Exception {
		Path mods = tmp.resolve("mods");
		Files.createDirectories(mods);
		Path source = tmp.resolve("new.jar");
		writeJar(source);
		ModUpdateService service = new ModUpdateService(config(source), mods);

		assertEquals(200, service.handle("{\"confirm\":\"update\"}").status());
		// The server is not stopped, so a second run must also work.
		assertEquals(200, service.handle("{\"confirm\":\"update\"}").status());
	}

	@Test
	void missingSourceFileFails(@TempDir Path tmp) throws Exception {
		Path mods = tmp.resolve("mods");
		Files.createDirectories(mods);
		ClaimMapConfig cfg = new ClaimMapConfig(Path.of("unused.properties"));
		cfg.statusModUpdateUrl = "file:" + tmp.resolve("does-not-exist.jar").toAbsolutePath();
		ModUpdateService service = new ModUpdateService(cfg, mods);

		assertEquals(502, service.handle("{\"confirm\":\"update\"}").status());
	}
}