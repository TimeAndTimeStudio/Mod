package studio.timeandtime.claimmap.status;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.server.level.ServerPlayer;
import studio.timeandtime.claimmap.ClaimMap;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

/**
 * Detailed, auto-sharding JSONL event journal for player, economy, anti-cheat,
 * and system events. Rolls over to a new shard file ({@code events-YYYY-MM-DD-NNNN.jsonl})
 * whenever the current file reaches {@link #MAX_SHARD_BYTES} (10 MiB) or a new day starts.
 */
public final class EventJournal {
	private static final Gson GSON = new GsonBuilder().create();
	private static final DateTimeFormatter DAY = DateTimeFormatter.ISO_LOCAL_DATE;
	private static final long MAX_SHARD_BYTES = 10L * 1024L * 1024L;

	private final Path dir;
	private final int retentionDays;
	private final ExecutorService writer;

	private String currentDay = "";
	private int currentShard = 1;
	private Path currentFile;

	public EventJournal(Path dir, int retentionDays) {
		this.dir = dir;
		this.retentionDays = Math.max(1, retentionDays);
		this.writer = Executors.newSingleThreadExecutor(r -> {
			Thread t = new Thread(r, "timesmp-events");
			t.setDaemon(true);
			return t;
		});
	}

	public void log(String category, String event, String player, String uuid,
			String world, Integer x, Integer y, Integer z, String detail) {
		long now = System.currentTimeMillis();
		JsonObject o = new JsonObject();
		o.addProperty("t", now);
		o.addProperty("cat", category == null ? "system" : category);
		o.addProperty("event", event == null ? "" : event);
		if (player != null && !player.isBlank()) o.addProperty("player", player);
		if (uuid != null && !uuid.isBlank()) o.addProperty("uuid", uuid);
		if (world != null && !world.isBlank()) o.addProperty("world", world);
		if (x != null && y != null && z != null) {
			o.addProperty("x", x);
			o.addProperty("y", y);
			o.addProperty("z", z);
		}
		if (detail != null && !detail.isBlank()) o.addProperty("detail", detail);
		String line = GSON.toJson(o) + "\n";
		writer.execute(() -> writeLine(now, line));
	}

	public void logPlayer(ServerPlayer p, String event, String detail) {
		if (p == null) return;
		String world = p.level() != null ? p.level().dimension().toString() : "";
		log("player", event, p.getScoreboardName(), p.getUUID().toString(),
				world, p.getBlockX(), p.getBlockY(), p.getBlockZ(), detail);
	}

	private synchronized void writeLine(long nowMs, String line) {
		try {
			Files.createDirectories(dir);
			String day = DAY.format(Instant.ofEpochMilli(nowMs).atZone(ZoneOffset.UTC).toLocalDate());
			if (!day.equals(currentDay) || currentFile == null) {
				currentDay = day;
				currentShard = findLatestShard(day);
				currentFile = shardPath(day, currentShard);
			}
			if (Files.exists(currentFile) && Files.size(currentFile) >= MAX_SHARD_BYTES) {
				currentShard++;
				currentFile = shardPath(day, currentShard);
			}
			Files.writeString(currentFile, line, StandardCharsets.UTF_8,
					StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[events] Failed to append event: {}", e.getMessage());
		}
	}

	private int findLatestShard(String day) {
		int best = 1;
		String prefix = "events-" + day + "-";
		try (Stream<Path> s = Files.list(dir)) {
			for (Path p : s.toList()) {
				String name = p.getFileName().toString();
				if (name.startsWith(prefix) && name.endsWith(".jsonl")) {
					String num = name.substring(prefix.length(), name.length() - ".jsonl".length());
					try {
						best = Math.max(best, Integer.parseInt(num));
					} catch (NumberFormatException ignored) {
					}
				}
			}
		} catch (IOException ignored) {
		}
		return best;
	}

	private Path shardPath(String day, int shard) {
		return dir.resolve(String.format("events-%s-%04d.jsonl", day, shard));
	}

	public void pruneOld() {
		writer.execute(() -> {
			if (!Files.exists(dir)) return;
			LocalDate cutoff = LocalDate.now(ZoneOffset.UTC).minusDays(retentionDays);
			try (Stream<Path> s = Files.list(dir)) {
				s.forEach(p -> {
					String name = p.getFileName().toString();
					if (!name.startsWith("events-") || !name.endsWith(".jsonl") || name.length() < 23) return;
					try {
						LocalDate d = LocalDate.parse(name.substring(7, 17), DAY);
						if (d.isBefore(cutoff)) Files.deleteIfExists(p);
					} catch (Exception ignored) {
					}
				});
			} catch (IOException ignored) {
			}
		});
	}

	public void shutdown() {
		writer.shutdown();
	}

	public List<JsonObject> readRecent(int limit, String catFilter, String playerFilter) {
		List<JsonObject> out = new ArrayList<>();
		if (!Files.exists(dir)) return out;
		List<Path> files = new ArrayList<>();
		try (Stream<Path> s = Files.list(dir)) {
			s.filter(p -> p.getFileName().toString().startsWith("events-")
					&& p.getFileName().toString().endsWith(".jsonl"))
					.sorted(Comparator.reverseOrder())
					.forEach(files::add);
		} catch (IOException e) {
			return out;
		}
		for (Path file : files) {
			List<JsonObject> buf = new ArrayList<>();
			try (BufferedReader br = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
				String line;
				while ((line = br.readLine()) != null) {
					if (line.isBlank()) continue;
					try {
						JsonObject o = JsonParser.parseString(line).getAsJsonObject();
						if (catFilter != null && !catFilter.isBlank()
								&& (!o.has("cat") || !catFilter.equalsIgnoreCase(o.get("cat").getAsString()))) {
							continue;
						}
						if (playerFilter != null && !playerFilter.isBlank()
								&& (!o.has("player") || !playerFilter.equalsIgnoreCase(o.get("player").getAsString()))) {
							continue;
						}
						buf.add(o);
					} catch (RuntimeException ignored) {
					}
				}
			} catch (IOException ignored) {
			}
			for (int i = buf.size() - 1; i >= 0 && out.size() < limit; i--) {
				out.add(buf.get(i));
			}
			if (out.size() >= limit) break;
		}
		return out;
	}

	public String toJson(int limit, String cat, String player) {
		JsonObject root = new JsonObject();
		JsonArray arr = new JsonArray();
		for (JsonObject o : readRecent(limit, cat, player)) arr.add(o);
		root.add("events", arr);
		return GSON.toJson(root);
	}

	public String toCsv(int limit, String cat, String player) {
		StringBuilder sb = new StringBuilder("time_iso,unix_ms,cat,event,player,world,x,y,z,detail\n");
		for (JsonObject o : readRecent(limit, cat, player)) {
			long t = o.has("t") ? o.get("t").getAsLong() : 0L;
			sb.append(Instant.ofEpochMilli(t)).append(',')
					.append(t).append(',')
					.append(csv(str(o, "cat"))).append(',')
					.append(csv(str(o, "event"))).append(',')
					.append(csv(str(o, "player"))).append(',')
					.append(csv(str(o, "world"))).append(',')
					.append(o.has("x") ? o.get("x").getAsInt() : "").append(',')
					.append(o.has("y") ? o.get("y").getAsInt() : "").append(',')
					.append(o.has("z") ? o.get("z").getAsInt() : "").append(',')
					.append(csv(str(o, "detail"))).append('\n');
		}
		return sb.toString();
	}

	private static String str(JsonObject o, String k) {
		return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
	}

	private static String csv(String s) {
		if (s == null) return "";
		if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
			return "\"" + s.replace("\"", "\"\"") + "\"";
		}
		return s;
	}
}
