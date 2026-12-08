package studio.timeandtime.claimmap.anticheat;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
import java.util.stream.Stream;

/**
 * Daily append-only JSONL log of anti-cheat violations with automatic retention
 * cleanup (30 days by default).
 */
public final class ViolationStore {
	private static final Gson GSON = new GsonBuilder().create();
	private static final DateTimeFormatter DAY = DateTimeFormatter.ISO_LOCAL_DATE;

	public record Record(long t, String uuid, String player, String check, int vl, String action, String detail) {
	}

	private final Path dir;
	private final int retentionDays;

	public ViolationStore(Path dir, int retentionDays) {
		this.dir = dir;
		this.retentionDays = Math.max(1, retentionDays);
	}

	public synchronized void append(Record rec) {
		try {
			Files.createDirectories(dir);
			LocalDate today = Instant.ofEpochMilli(rec.t()).atZone(ZoneOffset.UTC).toLocalDate();
			Path file = dir.resolve("violations-" + DAY.format(today) + ".jsonl");
			JsonObject o = new JsonObject();
			o.addProperty("t", rec.t());
			o.addProperty("uuid", rec.uuid());
			o.addProperty("player", rec.player());
			o.addProperty("check", rec.check());
			o.addProperty("vl", rec.vl());
			o.addProperty("action", rec.action());
			o.addProperty("detail", rec.detail());
			Files.writeString(file, GSON.toJson(o) + "\n", StandardCharsets.UTF_8,
					StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[anticheat] Could not write violation log: {}", e.getMessage());
		}
	}

	public synchronized void pruneOld() {
		if (!Files.exists(dir)) return;
		LocalDate cutoff = LocalDate.now(ZoneOffset.UTC).minusDays(retentionDays);
		try (Stream<Path> files = Files.list(dir)) {
			files.forEach(p -> {
				String name = p.getFileName().toString();
				if (!name.startsWith("violations-") || !name.endsWith(".jsonl")) return;
				String datePart = name.substring("violations-".length(), name.length() - ".jsonl".length());
				try {
					LocalDate d = LocalDate.parse(datePart, DAY);
					if (d.isBefore(cutoff)) Files.deleteIfExists(p);
				} catch (Exception ignored) {
				}
			});
		} catch (IOException ignored) {
		}
	}

	public List<Record> readRecent(int maxRecords) {
		List<Record> out = new ArrayList<>();
		if (!Files.exists(dir)) return out;
		List<Path> files = new ArrayList<>();
		try (Stream<Path> s = Files.list(dir)) {
			s.filter(p -> p.getFileName().toString().startsWith("violations-")
					&& p.getFileName().toString().endsWith(".jsonl"))
					.sorted(Comparator.reverseOrder())
					.forEach(files::add);
		} catch (IOException e) {
			return out;
		}
		for (Path file : files) {
			List<Record> dayRecs = new ArrayList<>();
			try (BufferedReader br = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
				String line;
				while ((line = br.readLine()) != null) {
					if (line.isBlank()) continue;
					try {
						JsonObject o = JsonParser.parseString(line).getAsJsonObject();
						dayRecs.add(new Record(
								o.has("t") ? o.get("t").getAsLong() : 0L,
								o.has("uuid") ? o.get("uuid").getAsString() : "",
								o.has("player") ? o.get("player").getAsString() : "",
								o.has("check") ? o.get("check").getAsString() : "",
								o.has("vl") ? o.get("vl").getAsInt() : 0,
								o.has("action") ? o.get("action").getAsString() : "",
								o.has("detail") ? o.get("detail").getAsString() : ""
						));
					} catch (RuntimeException ignored) {
					}
				}
			} catch (IOException ignored) {
			}
			for (int i = dayRecs.size() - 1; i >= 0 && out.size() < maxRecords; i--) {
				out.add(dayRecs.get(i));
			}
			if (out.size() >= maxRecords) break;
		}
		return out;
	}

	public String toJson(int limit) {
		JsonObject root = new JsonObject();
		JsonArray arr = new JsonArray();
		for (Record r : readRecent(limit)) {
			JsonObject o = new JsonObject();
			o.addProperty("t", r.t());
			o.addProperty("player", r.player());
			o.addProperty("check", r.check());
			o.addProperty("vl", r.vl());
			o.addProperty("action", r.action());
			o.addProperty("detail", r.detail());
			arr.add(o);
		}
		root.add("violations", arr);
		return GSON.toJson(root);
	}

	public String toCsv(int limit) {
		StringBuilder sb = new StringBuilder("time_iso,unix_ms,player,check,vl,action,detail\n");
		for (Record r : readRecent(limit)) {
			sb.append(Instant.ofEpochMilli(r.t())).append(',')
					.append(r.t()).append(',')
					.append(csv(r.player())).append(',')
					.append(csv(r.check())).append(',')
					.append(r.vl()).append(',')
					.append(csv(r.action())).append(',')
					.append(csv(r.detail())).append('\n');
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
