package studio.timeandtime.claimmap.status;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import studio.timeandtime.claimmap.ClaimMap;
import studio.timeandtime.claimmap.ClaimMapConfig;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Server-side "update mod" action used by the dashboard.
 *
 * <p>The owner presses the button, the server downloads {@code timesmp.jar}
 * from the configured source, checks that it really is a Time SMP Fabric jar,
 * backs up the installed jar and replaces {@code mods/timesmp.jar} atomically.
 * The server is <b>not</b> stopped: the running JVM keeps using the old jar and
 * the new one is loaded the next time the owner restarts the server.
 *
 * <p>Writes still pass {@link WriteAuth} (CSRF + same-origin + rate limit) and
 * the request must carry an explicit confirmation value. The download source is
 * fixed in the config, so a caller can only re-fetch the trusted jar.
 */
public final class ModUpdateService {
	public static final String CONFIRM = "update";
	private static final long MIN_BYTES = 10_000L;
	private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

	/** HTTP status plus a JSON body. */
	public record Reply(int status, String json) {
	}

	private final ClaimMapConfig config;
	private final Path modsDir;
	private final Path target;
	private final HttpClient client;
	private final AtomicBoolean busy = new AtomicBoolean(false);

	public ModUpdateService(ClaimMapConfig config, Path modsDir) {
		this.config = config;
		this.modsDir = modsDir;
		this.target = modsDir.resolve("timesmp.jar");
		this.client = HttpClient.newBuilder()
				.followRedirects(HttpClient.Redirect.NORMAL)
				.connectTimeout(Duration.ofSeconds(10))
				.build();
	}

	public Reply handle(String body) {
		if (!config.statusModUpdateEnabled) {
			return fail(403, "ปิดปุ่มอัปเดตอยู่ (statusModUpdateEnabled=false)");
		}
		JsonObject req = parse(body);
		if (req == null) return fail(400, "JSON ไม่ถูกต้อง");
		if (!CONFIRM.equals(str(req, "confirm"))) {
			return fail(400, "ต้องยืนยันด้วย confirm=\"" + CONFIRM + "\"");
		}
		if (!busy.compareAndSet(false, true)) {
			return fail(409, "กําลังอัปเดตอยู่ กรุณารอสักครู่");
		}

		Path tmp = null;
		try {
			tmp = downloadAndValidate();
			long bytes = Files.size(tmp);
			String backup = backupCurrent();
			replaceAtomically(tmp);
			tmp = null;

			JsonObject out = new JsonObject();
			out.addProperty("ok", true);
			out.addProperty("message", "อัปเดตม็อดแล้ว — รีสตาร์ทเซิร์ฟเวอร์เพื่อใช้งานเวอร์ชันใหม่");
			out.addProperty("bytes", bytes);
			out.addProperty("source", config.statusModUpdateUrl);
			out.addProperty("backup", backup == null ? "" : backup);
			return new Reply(200, out.toString());
		} catch (Exception e) {
			String message = shortMessage(e);
			ClaimMap.LOGGER.warn("[timesmp] Mod update failed: {}", message);
			return fail(502, "อัปเดตไม่สําเร็จ: " + message);
		} finally {
			if (tmp != null) {
				try {
					Files.deleteIfExists(tmp);
				} catch (IOException ignored) {
				}
			}
			busy.set(false);
		}
	}

	/** Downloads the configured source into a temporary file inside {@code mods/}. */
	private Path downloadAndValidate() throws Exception {
		String source = config.statusModUpdateUrl == null ? "" : config.statusModUpdateUrl.trim();
		if (source.isEmpty()) throw new IOException("ยังไม่ได้ตั้ง statusModUpdateUrl");
		Files.createDirectories(modsDir);
		Path tmp = Files.createTempFile(modsDir, ".timesmp-update-", ".tmp");
		try {
			if (source.startsWith("file:")) {
				Path from = filePath(source);
				if (!Files.isRegularFile(from)) throw new IOException("ไม่พบไฟล์ต้นทาง " + from);
				Files.copy(from, tmp, StandardCopyOption.REPLACE_EXISTING);
			} else if (source.startsWith("http://") || source.startsWith("https://")) {
				HttpRequest request = HttpRequest.newBuilder(URI.create(source))
						.timeout(Duration.ofSeconds(Math.max(10, config.statusModUpdateTimeoutSeconds)))
						.header("User-Agent", "TimeSMP-Status/1.0 (mod updater)")
						.header("Accept", "application/java-archive, application/octet-stream, */*")
						.GET()
						.build();
				HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
				if (response.statusCode() / 100 != 2) {
					throw new IOException("HTTP " + response.statusCode());
				}
				try (InputStream in = response.body()) {
					Files.copy(in, tmp, StandardCopyOption.REPLACE_EXISTING);
				}
			} else {
				throw new IOException("ต้นทางไม่รองรับ (ใช้ https:// หรือ file:/path)");
			}
			validate(tmp);
			return tmp;
		} catch (Exception e) {
			try {
				Files.deleteIfExists(tmp);
			} catch (IOException ignored) {
			}
			throw e;
		}
	}

	private static Path filePath(String source) {
		try {
			return Path.of(URI.create(source));
		} catch (RuntimeException e) {
			return Path.of(source.substring("file:".length()));
		}
	}

	/** Rejects anything that is not a plausible Time SMP Fabric jar. */
	private static void validate(Path file) throws IOException {
		long size = Files.size(file);
		if (size < MIN_BYTES) throw new IOException("ไฟล์เล็กเกินไป (" + size + " bytes)");
		byte[] magic = new byte[4];
		try (InputStream in = Files.newInputStream(file)) {
			int read = in.readNBytes(magic, 0, magic.length);
			if (read < magic.length || magic[0] != 'P' || magic[1] != 'K' || magic[2] != 3 || magic[3] != 4) {
				throw new IOException("ไม่ใช่ไฟล์ .jar (zip)");
			}
		}
		try (ZipFile zip = new ZipFile(file.toFile())) {
			ZipEntry meta = zip.getEntry("fabric.mod.json");
			if (meta == null) throw new IOException("ไม่พบ fabric.mod.json");
			String text;
			try (InputStream in = zip.getInputStream(meta)) {
				text = new String(in.readNBytes(64 * 1024), StandardCharsets.UTF_8);
			}
			if (!text.contains("timesmp")) {
				throw new IOException("ม็อดในไฟล์นี้ไม่ใช่ Time SMP");
			}
		}
	}

	/** Copies the installed jar aside so the owner can roll back. */
	private String backupCurrent() throws IOException {
		if (!Files.isRegularFile(target)) return "";
		Path backup = modsDir.resolve("timesmp.jar.bak-update-" + LocalDateTime.now().format(STAMP));
		Files.copy(target, backup, StandardCopyOption.REPLACE_EXISTING);
		return backup.getFileName().toString();
	}

	private void replaceAtomically(Path downloaded) throws IOException {
		try {
			Files.move(downloaded, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (AtomicMoveNotSupportedException e) {
			Files.move(downloaded, target, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	private static Reply fail(int status, String message) {
		JsonObject out = new JsonObject();
		out.addProperty("ok", false);
		out.addProperty("message", message);
		return new Reply(status, out.toString());
	}

	private static JsonObject parse(String body) {
		if (body == null || body.isBlank()) return null;
		try {
			var parsed = JsonParser.parseString(body);
			return parsed != null && parsed.isJsonObject() ? parsed.getAsJsonObject() : null;
		} catch (RuntimeException e) {
			return null;
		}
	}

	private static String str(JsonObject o, String key) {
		if (o == null || !o.has(key) || o.get(key).isJsonNull()) return "";
		try {
			return o.get(key).getAsString();
		} catch (RuntimeException e) {
			return "";
		}
	}

	private static String shortMessage(Throwable t) {
		String message = t.getMessage();
		if (message == null || message.isBlank()) return t.getClass().getSimpleName();
		return message.length() > 200 ? message.substring(0, 200) : message;
	}
}
