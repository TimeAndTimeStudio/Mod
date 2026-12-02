package studio.timeandtime.claimmap.status;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import studio.timeandtime.claimmap.ClaimMap;
import studio.timeandtime.claimmap.ClaimMapConfig;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Server-side Modrinth update checker (PHASE P17).
 *
 * <p>The browser never talks to Modrinth: the server hashes every jar in
 * {@code mods/}, asks Modrinth for the version each hash belongs to and for the
 * latest build matching the configured loader/game version, then caches the
 * result in {@code config/timesmp/status/modrinth-cache.json}. The dashboard
 * reads the cache and can trigger a manual refresh with
 * {@code /api/mods/updates?refresh=1}. Nothing is ever downloaded or replaced.
 */
public final class ModrinthUpdater {
	private static final String API = "https://api.modrinth.com/v2";
	private static final String USER_AGENT = "TimeSMP-Status/1.0 (server dashboard)";
	private static final int HASH_BATCH = 100;
	private static final Gson GSON = new GsonBuilder().create();

	/** One jar's update state. {@code found=false} means Modrinth does not know the hash. */
	public record ModEntry(
			String file,
			String sha1,
			boolean found,
			String title,
			String slug,
			String projectId,
			String currentVersion,
			String currentVersionId,
			String latestVersion,
			String latestVersionId,
			String latestDate,
			boolean updateAvailable,
			String pageUrl,
			String note
	) {
		JsonObject toJson() {
			JsonObject o = new JsonObject();
			o.addProperty("file", file);
			o.addProperty("sha1", sha1);
			o.addProperty("found", found);
			o.addProperty("title", title);
			o.addProperty("slug", slug);
			o.addProperty("projectId", projectId);
			o.addProperty("currentVersion", currentVersion);
			o.addProperty("latestVersion", latestVersion);
			o.addProperty("latestDate", latestDate);
			o.addProperty("updateAvailable", updateAvailable);
			o.addProperty("pageUrl", pageUrl);
			o.addProperty("note", note);
			return o;
		}
	}

	private final Path modsDir;
	private final Path cacheFile;
	private final ClaimMapConfig config;
	private final String gameVersion;
	private final String loader;
	private final HttpClient client;
	private final ExecutorService worker;
	private final AtomicBoolean refreshing = new AtomicBoolean(false);
	private final Object attemptLock = new Object();

	private volatile long checkedAt;
	private volatile long lastAttemptMs;
	private volatile String error = "";
	private volatile List<ModEntry> mods = List.of();

	public ModrinthUpdater(Path modsDir, Path cacheDir, ClaimMapConfig config,
	                       String gameVersion, String loader) {
		this.modsDir = modsDir;
		this.cacheFile = cacheDir.resolve("modrinth-cache.json");
		this.config = config;
		this.gameVersion = gameVersion;
		this.loader = loader;
		this.client = HttpClient.newBuilder()
				.connectTimeout(Duration.ofSeconds(Math.max(3, config.statusModrinthTimeoutSeconds)))
				.followRedirects(HttpClient.Redirect.NORMAL)
				.build();
		this.worker = Executors.newSingleThreadExecutor(r -> {
			Thread t = new Thread(r, "timesmp-modrinth");
			t.setDaemon(true);
			return t;
		});
		loadCache();
	}

	/** Dashboard JSON. Triggers a background refresh when asked or when the cache is stale. */
	public String json(boolean forceRefresh) {
		maybeRefresh(forceRefresh);

		JsonObject root = new JsonObject();
		root.addProperty("enabled", config.statusModrinthEnabled);
		root.addProperty("refreshing", refreshing.get());
		root.addProperty("autoCheck", config.statusModrinthAutoCheck);
		root.addProperty("intervalHours", Math.max(1, config.statusModrinthCheckHours));
		root.addProperty("checkedAt", checkedAt);
		root.addProperty("gameVersion", gameVersion);
		root.addProperty("loader", loader);
		root.addProperty("error", error == null ? "" : error);
		// "Update mod + stop server" button: the browser only needs to know
		// where the server will download from and whether a token is required.
		root.addProperty("updateEnabled", config.statusModUpdateEnabled);
		root.addProperty("updateUrl", config.statusModUpdateUrl == null ? "" : config.statusModUpdateUrl);
		root.addProperty("updateTokenRequired",
				config.statusModUpdateToken != null && !config.statusModUpdateToken.isBlank());

		JsonArray arr = new JsonArray();
		int found = 0;
		int updates = 0;
		List<ModEntry> snapshot = mods;
		for (ModEntry m : snapshot) {
			if (m.found()) found++;
			if (m.updateAvailable()) updates++;
			arr.add(m.toJson());
		}
		root.addProperty("total", snapshot.size());
		root.addProperty("found", found);
		root.addProperty("updates", updates);
		root.add("mods", arr);
		return root.toString();
	}

	public void shutdown() {
		worker.shutdownNow();
	}

	private void maybeRefresh(boolean force) {
		if (!config.statusModrinthEnabled) return;
		long now = System.currentTimeMillis();
		if (force) {
			synchronized (attemptLock) {
				// A manual click is cheap to honour, but do not let a held-down
				// button hammer Modrinth: one attempt per 10 seconds.
				if (now - lastAttemptMs < 10_000L) return;
				lastAttemptMs = now;
			}
			trigger();
			return;
		}
		if (!config.statusModrinthAutoCheck) return;
		long interval = Math.max(1, config.statusModrinthCheckHours) * 3_600_000L;
		if (checkedAt > 0 && now - checkedAt < interval) return;
		synchronized (attemptLock) {
			if (now - lastAttemptMs < 60_000L) return;
			lastAttemptMs = now;
		}
		trigger();
	}

	private void trigger() {
		if (!refreshing.compareAndSet(false, true)) return;
		worker.submit(() -> {
			try {
				doRefresh();
				error = "";
			} catch (Exception e) {
				error = "ตรวจสอบไม่สำเร็จ: " + shortMessage(e);
				ClaimMap.LOGGER.warn("[timesmp] Modrinth check failed: {}", e.getMessage());
			} finally {
				refreshing.set(false);
			}
		});
	}

	private void doRefresh() throws Exception {
		Map<String, Path> byHash = new HashMap<>();
		List<String> hashes = new ArrayList<>();
		if (Files.isDirectory(modsDir)) {
			try (DirectoryStream<Path> stream = Files.newDirectoryStream(modsDir, "*.jar")) {
				for (Path jar : stream) {
					if (!Files.isRegularFile(jar)) continue;
					String hash;
					try {
						hash = sha1(jar);
					} catch (IOException e) {
						continue;
					}
					if (byHash.putIfAbsent(hash, jar) == null) hashes.add(hash);
				}
			}
		} else {
			throw new IOException("ไม่พบโฟลเดอร์ mods");
		}

		Map<String, JsonObject> current = new HashMap<>();
		Map<String, JsonObject> latest = new HashMap<>();
		for (int i = 0; i < hashes.size(); i += HASH_BATCH) {
			List<String> chunk = hashes.subList(i, Math.min(hashes.size(), i + HASH_BATCH));
			collectVersions(current, chunk, false);
			collectVersions(latest, chunk, true);
		}

		// Project titles/slugs for everything Modrinth recognised.
		Set<String> projectIds = new LinkedHashSet<>();
		for (JsonObject v : current.values()) addProjectId(projectIds, v);
		for (JsonObject v : latest.values()) addProjectId(projectIds, v);
		Map<String, JsonObject> projects = fetchProjects(projectIds);

		List<ModEntry> out = new ArrayList<>();
		for (String hash : hashes) {
			Path jar = byHash.get(hash);
			JsonObject cur = current.get(hash);
			JsonObject lat = latest.get(hash);
			String file = jar == null ? hash : jar.getFileName().toString();
			if (cur == null && lat == null) {
				out.add(new ModEntry(file, hash, false, file, "", "", "", "", "", "", "",
						false, "", "ไม่พบบน Modrinth (บิลด์เอง/ไทม์ไลน์)"));
				continue;
			}
			JsonObject ref = cur != null ? cur : lat;
			String projectId = str(ref, "project_id");
			JsonObject project = projects.get(projectId);
			String title = project != null ? str(project, "title") : "";
			String slug = project != null ? str(project, "slug") : "";
			if (title == null || title.isBlank()) title = file;
			String currentVersion = cur == null ? "" : versionLabel(cur);
			String latestVersion = lat == null ? "" : versionLabel(lat);
			String currentId = cur == null ? "" : str(cur, "id");
			String latestId = lat == null ? "" : str(lat, "id");
			boolean update = cur != null && lat != null && !currentId.isEmpty()
					&& !latestId.isEmpty() && !currentId.equals(latestId);
			String page = "";
			if (slug != null && !slug.isBlank()) {
				page = "https://modrinth.com/mod/" + slug;
			} else if (projectId != null && !projectId.isBlank()) {
				page = "https://modrinth.com/project/" + projectId;
			}
			String note = "";
			if (cur == null && lat != null) note = "ไม่รู้เวอร์ชันที่ติดตั้ง แต่ Modrinth มีรุ่นที่ตรงเงื่อนไข";
			out.add(new ModEntry(file, hash, true, title, slug == null ? "" : slug,
					projectId == null ? "" : projectId, currentVersion, currentId,
					latestVersion, latestId, lat == null ? "" : str(lat, "date_published"),
					update, page, note));
		}
		out.sort(Comparator.comparing(ModEntry::title, String.CASE_INSENSITIVE_ORDER)
				.thenComparing(ModEntry::file, String.CASE_INSENSITIVE_ORDER));

		mods = List.copyOf(out);
		checkedAt = System.currentTimeMillis();
		saveCache();
	}

	private void collectVersions(Map<String, JsonObject> out, List<String> chunk, boolean updateEndpoint)
			throws IOException, InterruptedException {
		JsonObject body = new JsonObject();
		JsonArray arr = new JsonArray();
		for (String hash : chunk) arr.add(hash);
		body.add("hashes", arr);
		body.addProperty("algorithm", "sha1");
		if (updateEndpoint) {
			JsonArray loaders = new JsonArray();
			loaders.add(loader);
			JsonArray versions = new JsonArray();
			versions.add(gameVersion);
			body.add("loaders", loaders);
			body.add("game_versions", versions);
		}
		String url = API + (updateEndpoint ? "/version_files/update" : "/version_files");
		JsonElement parsed = postJson(url, body.toString());
		if (parsed == null || !parsed.isJsonObject()) return;
		JsonObject map = parsed.getAsJsonObject();
		for (Map.Entry<String, JsonElement> e : map.entrySet()) {
			if (e.getValue().isJsonObject()) out.put(e.getKey(), e.getValue().getAsJsonObject());
		}
	}

	private Map<String, JsonObject> fetchProjects(Set<String> ids) throws IOException, InterruptedException {
		Map<String, JsonObject> out = new HashMap<>();
		if (ids.isEmpty()) return out;
		List<String> list = new ArrayList<>(ids);
		for (int i = 0; i < list.size(); i += HASH_BATCH) {
			List<String> chunk = list.subList(i, Math.min(list.size(), i + HASH_BATCH));
			JsonArray arr = new JsonArray();
			for (String id : chunk) arr.add(id);
			String url = API + "/projects?ids=" + URLEncoder.encode(arr.toString(), StandardCharsets.UTF_8);
			JsonElement parsed = getJson(url);
			if (parsed == null || !parsed.isJsonArray()) continue;
			for (JsonElement e : parsed.getAsJsonArray()) {
				if (!e.isJsonObject()) continue;
				JsonObject o = e.getAsJsonObject();
				out.put(str(o, "id"), o);
			}
		}
		return out;
	}

	private JsonElement postJson(String url, String body) throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofSeconds(Math.max(3, config.statusModrinthTimeoutSeconds)))
				.header("User-Agent", USER_AGENT)
				.header("Accept", "application/json")
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
				.build();
		return send(request);
	}

	private JsonElement getJson(String url) throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(URI.create(url))
				.timeout(Duration.ofSeconds(Math.max(3, config.statusModrinthTimeoutSeconds)))
				.header("User-Agent", USER_AGENT)
				.header("Accept", "application/json")
				.GET()
				.build();
		return send(request);
	}

	private JsonElement send(HttpRequest request) throws IOException, InterruptedException {
		HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (response.statusCode() / 100 != 2) {
			throw new IOException("Modrinth HTTP " + response.statusCode());
		}
		String text = response.body();
		if (text == null || text.isBlank()) return null;
		return JsonParser.parseString(text);
	}

	private static void addProjectId(Set<String> ids, JsonObject version) {
		String id = str(version, "project_id");
		if (id != null && !id.isBlank()) ids.add(id);
	}

	private static String versionLabel(JsonObject version) {
		if (version == null) return "";
		String number = str(version, "version_number");
		if (number != null && !number.isBlank()) return number;
		String name = str(version, "name");
		return name == null ? "" : name;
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
		String m = t.getMessage();
		if (m == null || m.isBlank()) return t.getClass().getSimpleName();
		return m.length() > 160 ? m.substring(0, 160) : m;
	}

	private static String sha1(Path file) throws IOException {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-1");
			try (InputStream in = Files.newInputStream(file)) {
				byte[] buffer = new byte[8192];
				int read;
				while ((read = in.read(buffer)) >= 0) {
					if (read > 0) digest.update(buffer, 0, read);
				}
			}
			byte[] bytes = digest.digest();
			StringBuilder sb = new StringBuilder(bytes.length * 2);
			for (byte b : bytes) sb.append(Character.forDigit((b >> 4) & 0xF, 16))
					.append(Character.forDigit(b & 0xF, 16));
			return sb.toString();
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IOException("SHA-1 unavailable", e);
		}
	}

	private void loadCache() {
		if (!Files.exists(cacheFile)) return;
		try {
			JsonElement parsed = JsonParser.parseString(Files.readString(cacheFile, StandardCharsets.UTF_8));
			if (!parsed.isJsonObject()) return;
			JsonObject root = parsed.getAsJsonObject();
			String storedGame = str(root, "gameVersion");
			String storedLoader = str(root, "loader");
			long at = root.has("checkedAt") ? root.get("checkedAt").getAsLong() : 0L;
			List<ModEntry> list = new ArrayList<>();
			if (root.has("mods") && root.get("mods").isJsonArray()) {
				for (JsonElement e : root.getAsJsonArray("mods")) {
					if (!e.isJsonObject()) continue;
					JsonObject o = e.getAsJsonObject();
					list.add(new ModEntry(
							str(o, "file"), str(o, "sha1"),
							o.has("found") && o.get("found").getAsBoolean(),
							str(o, "title"), str(o, "slug"), str(o, "projectId"),
							str(o, "currentVersion"), "", str(o, "latestVersion"), "",
							str(o, "latestDate"),
							o.has("updateAvailable") && o.get("updateAvailable").getAsBoolean(),
							str(o, "pageUrl"), str(o, "note")));
				}
			}
			mods = List.copyOf(list);
			// A cache produced for another game version/loader is shown but treated
			// as stale so the next page load refreshes it.
			if (storedGame.equals(gameVersion) && storedLoader.equals(loader)) {
				checkedAt = at;
			}
		} catch (RuntimeException | IOException e) {
			ClaimMap.LOGGER.debug("[timesmp] Could not read modrinth cache: {}", e.getMessage());
		}
	}

	private void saveCache() {
		JsonObject root = new JsonObject();
		root.addProperty("checkedAt", checkedAt);
		root.addProperty("gameVersion", gameVersion);
		root.addProperty("loader", loader);
		JsonArray arr = new JsonArray();
		for (ModEntry m : mods) arr.add(m.toJson());
		root.add("mods", arr);
		try {
			Path parent = cacheFile.getParent();
			if (parent != null) Files.createDirectories(parent);
			Path tmp = cacheFile.resolveSibling(cacheFile.getFileName() + ".tmp");
			Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8,
					StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
			try {
				Files.move(tmp, cacheFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException e) {
				Files.move(tmp, cacheFile, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[timesmp] Could not write modrinth cache: {}", e.getMessage());
		}
	}
}
