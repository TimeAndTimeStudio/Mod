package studio.timeandtime.claimmap.status;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import studio.timeandtime.claimmap.ClaimMap;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tracks cumulative online playtime (in seconds / hours) per player, persisted
 * to {@code config/timesmp/playtime.json}.
 */
public final class PlaytimeStore {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	public static final class Entry {
		public final String uuid;
		public volatile String name;
		public volatile long seconds;
		public volatile long lastSeenMs;

		public Entry(String uuid, String name, long seconds, long lastSeenMs) {
			this.uuid = uuid;
			this.name = name;
			this.seconds = seconds;
			this.lastSeenMs = lastSeenMs;
		}
	}

	private final Path file;
	private final Map<String, Entry> entries = new ConcurrentHashMap<>();
	private long lastSaveMs;

	public PlaytimeStore(Path file) {
		this.file = file;
		load();
	}

	public synchronized void load() {
		if (!Files.exists(file)) return;
		try {
			JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
			JsonObject players = root.getAsJsonObject("players");
			if (players == null) return;
			for (Map.Entry<String, JsonElement> e : players.entrySet()) {
				if (!e.getValue().isJsonObject()) continue;
				JsonObject o = e.getValue().getAsJsonObject();
				String name = o.has("name") ? o.get("name").getAsString() : e.getKey();
				long sec = o.has("seconds") ? o.get("seconds").getAsLong() : 0L;
				long seen = o.has("lastSeenMs") ? o.get("lastSeenMs").getAsLong() : 0L;
				entries.put(e.getKey(), new Entry(e.getKey(), name, Math.max(0L, sec), seen));
			}
		} catch (Exception e) {
			ClaimMap.LOGGER.warn("[playtime] Could not load {}: {}", file, e.getMessage());
		}
	}

	public synchronized void save() {
		try {
			if (file.getParent() != null) Files.createDirectories(file.getParent());
			JsonObject root = new JsonObject();
			root.addProperty("version", 1);
			JsonObject players = new JsonObject();
			for (Entry en : entries.values()) {
				JsonObject o = new JsonObject();
				o.addProperty("name", en.name);
				o.addProperty("seconds", en.seconds);
				o.addProperty("hours", Math.round(en.seconds / 36.0) / 100.0);
				o.addProperty("lastSeenMs", en.lastSeenMs);
				players.add(en.uuid, o);
			}
			root.add("players", players);
			Path tmp = file.resolveSibling("playtime.json.tmp");
			Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[playtime] Could not save {}: {}", file, e.getMessage());
		}
	}

	public void tick(MinecraftServer server) {
		if (server.getTickCount() % 20 != 0) return;
		long now = System.currentTimeMillis();
		boolean any = false;
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			String id = p.getUUID().toString();
			Entry en = entries.computeIfAbsent(id, k -> new Entry(k, p.getScoreboardName(), 0L, now));
			en.name = p.getScoreboardName();
			en.seconds++;
			en.lastSeenMs = now;
			any = true;
		}
		if (any && now - lastSaveMs >= 60_000L) {
			lastSaveMs = now;
			save();
		}
	}

	public long secondsOf(UUID uuid) {
		if (uuid == null) return 0L;
		Entry en = entries.get(uuid.toString());
		return en == null ? 0L : en.seconds;
	}

	public List<Entry> top(int limit) {
		List<Entry> list = new ArrayList<>(entries.values());
		list.sort(Comparator.comparingLong((Entry e) -> e.seconds).reversed());
		return list.size() <= limit ? list : list.subList(0, limit);
	}

	public static String formatThai(long totalSeconds) {
		long hours = totalSeconds / 3600L;
		long mins = (totalSeconds % 3600L) / 60L;
		return hours + " ชม. " + mins + " นาที";
	}

	public String toJson() {
		JsonObject root = new JsonObject();
		JsonArray arr = new JsonArray();
		for (Entry en : top(500)) {
			JsonObject o = new JsonObject();
			o.addProperty("uuid", en.uuid);
			o.addProperty("player", en.name);
			o.addProperty("seconds", en.seconds);
			o.addProperty("hours", Math.round(en.seconds / 36.0) / 100.0);
			o.addProperty("formatted", formatThai(en.seconds));
			o.addProperty("lastSeenMs", en.lastSeenMs);
			arr.add(o);
		}
		root.add("players", arr);
		return GSON.toJson(root);
	}

	public String toCsv() {
		StringBuilder sb = new StringBuilder("player,uuid,hours,seconds,formatted,last_seen_iso\n");
		for (Entry en : top(1000)) {
			double hours = en.seconds / 3600.0;
			String seen = en.lastSeenMs > 0 ? Instant.ofEpochMilli(en.lastSeenMs).toString() : "";
			sb.append(csv(en.name)).append(',')
					.append(en.uuid).append(',')
					.append(String.format(Locale.ROOT, "%.2f", hours)).append(',')
					.append(en.seconds).append(',')
					.append(csv(formatThai(en.seconds))).append(',')
					.append(seen).append('\n');
		}
		return sb.toString();
	}

	private static String csv(String s) {
		if (s == null) return "";
		if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
			return "\"" + s.replace("\"", "\"\"") + "\"";
		}
		return s;
	}
}
