package studio.timeandtime.claimmap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.lang.reflect.Type;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Remembers each player's most recent death (dimension, coordinates, time) so
 * {@code /d} can report it later. Kept in {@code config/timesmp/lastdeath.json}
 * and rewritten whenever a player dies.
 */
public final class LastDeathStore {

	/** One death: the dimension id and label, the exact position, and when it happened. */
	public record Death(String dim, String dimLabel, double x, double y, double z, long atMs) {}

	private static final Type MAP_TYPE = new TypeToken<Map<String, Death>>() {}.getType();

	private final Map<String, Death> deaths = new HashMap<>();
	private final File file;
	private final Gson gson = new GsonBuilder().setPrettyPrinting().create();

	public LastDeathStore(File file) {
		this.file = file;
		load();
	}

	/** Records {@code player}'s death, replacing any earlier one, and saves to disk. */
	public synchronized void record(UUID player, String dim, String dimLabel, double x, double y, double z, long atMs) {
		deaths.put(player.toString(), new Death(dim, dimLabel, x, y, z, atMs));
		save();
	}

	/** The last recorded death, or {@code null} when there is none. */
	public synchronized Death get(UUID player) {
		return player == null ? null : deaths.get(player.toString());
	}

	private void load() {
		if (file == null || !file.exists()) return;
		try (FileReader reader = new FileReader(file)) {
			Map<String, Death> loaded = gson.fromJson(reader, MAP_TYPE);
			if (loaded != null) deaths.putAll(loaded);
		} catch (Exception ignored) {}
	}

	private void save() {
		if (file == null) return;
		try {
			if (file.getParentFile() != null) file.getParentFile().mkdirs();
			try (FileWriter writer = new FileWriter(file, false)) {
				gson.toJson(deaths, writer);
			}
		} catch (Exception ignored) {}
	}
}
