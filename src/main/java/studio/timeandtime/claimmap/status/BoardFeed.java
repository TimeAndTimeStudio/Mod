package studio.timeandtime.claimmap.status;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import studio.timeandtime.claimmap.ClaimMap;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.stream.Stream;

/**
 * The order/auction notification feed behind the web dashboard. Every time an
 * order or auction changes ({@link studio.timeandtime.claimmap.OrderBoardFeed},
 * {@link studio.timeandtime.claimmap.AuctionBoardFeed}) the same embed is
 * recorded here, so the dashboard "แชท & ประกาศ" page can show the card.
 *
 * <p>Newest first in memory (capped at {@link #MAX_ENTRIES}) and persisted as
 * JSONL, so the feed survives a server restart. The file is rewritten once it
 * grows past {@link #MAX_FILE_BYTES}, keeping only the in-memory entries.
 */
public final class BoardFeed {
	private static final Gson GSON = new GsonBuilder().create();
	private static final int MAX_ENTRIES = 1000;
	private static final long MAX_FILE_BYTES = 4L * 1024L * 1024L;

	private final Path file;
	private final Deque<JsonObject> entries = new ArrayDeque<>();
	private final Object lock = new Object();

	public BoardFeed(Path file) {
		this.file = file;
		load();
	}

	/**
	 * Records one notification card. {@code kind} is "order" or "auction";
	 * {@code embed} is the embed object (title, color, fields).
	 */
	public void record(String kind, String id, JsonObject embed) {
		if (embed == null) return;
		JsonObject o = new JsonObject();
		o.addProperty("t", System.currentTimeMillis());
		o.addProperty("kind", kind == null ? "" : kind);
		if (id != null && !id.isBlank()) o.addProperty("id", id);
		o.add("embed", embed);
		synchronized (lock) {
			entries.addFirst(o);
			while (entries.size() > MAX_ENTRIES) entries.removeLast();
			append(o);
		}
	}

	/** Newest-first feed, optionally filtered to one {@code kind}. */
	public String toJson(int limit, String kind) {
		int cap = Math.max(1, Math.min(limit, MAX_ENTRIES));
		JsonArray arr = new JsonArray();
		synchronized (lock) {
			for (JsonObject o : entries) {
				if (arr.size() >= cap) break;
				if (kind != null && !kind.isBlank() && !kind.equalsIgnoreCase(str(o, "kind"))) continue;
				arr.add(o);
			}
		}
		JsonObject root = new JsonObject();
		root.addProperty("count", arr.size());
		root.add("feed", arr);
		return GSON.toJson(root);
	}

	private void append(JsonObject o) {
		if (file == null) return;
		try {
			if (Files.exists(file)) {
				if (Files.size(file) >= MAX_FILE_BYTES) {
					rewrite();
					return;
				}
			} else if (file.getParent() != null) {
				Files.createDirectories(file.getParent());
			}
			Files.writeString(file, GSON.toJson(o) + "\n", StandardCharsets.UTF_8,
					StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[feed] Failed to append: {}", e.getMessage());
		}
	}

	/** Rewrites the file from the in-memory entries (oldest first). */
	private void rewrite() {
		if (file == null) return;
		try {
			StringBuilder sb = new StringBuilder();
			var it = entries.descendingIterator();
			while (it.hasNext()) sb.append(GSON.toJson(it.next())).append('\n');
			if (file.getParent() != null) Files.createDirectories(file.getParent());
			Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
			Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[feed] Failed to rewrite: {}", e.getMessage());
		}
	}

	private void load() {
		if (file == null || !Files.exists(file)) return;
		List<JsonObject> parsed = new ArrayList<>();
		try (Stream<String> lines = Files.lines(file, StandardCharsets.UTF_8)) {
			lines.forEach(line -> {
				if (line.isBlank()) return;
				try {
					JsonObject o = JsonParser.parseString(line).getAsJsonObject();
					if (o.has("embed")) parsed.add(o);
				} catch (RuntimeException ignored) {
				}
			});
		} catch (IOException e) {
			ClaimMap.LOGGER.warn("[feed] Failed to load: {}", e.getMessage());
			return;
		}
		synchronized (lock) {
			for (int i = parsed.size() - 1; i >= 0 && entries.size() < MAX_ENTRIES; i--) {
				entries.addLast(parsed.get(i));
			}
		}
	}

	/** Trims the persisted file down to the newest entries. */
	public void prune() {
		synchronized (lock) {
			rewrite();
		}
	}

	private static String str(JsonObject o, String k) {
		return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
	}
}
