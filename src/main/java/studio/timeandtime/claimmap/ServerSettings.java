package studio.timeandtime.claimmap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Server feature settings loaded from {@code config/timesmp/setting.json}
 * (or {@code setting.json} in root). Nether/The End access is not here anymore:
 * it is configured per world in that world's {@code world.json}.
 */
public final class ServerSettings {
	private static final Logger LOGGER = LoggerFactory.getLogger("timesmp-settings");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	private final Path file;

	public boolean backupEnabled = true;
	public String backupPath = "backups";
	public int maxBackups = 10;

	public ServerSettings() {
		Path configDir = FabricLoader.getInstance().getConfigDir().resolve("timesmp");
		this.file = configDir.resolve("setting.json");
		load();
	}

	public ServerSettings(Path file) {
		this.file = file;
		load();
	}

	public void load() {
		if (file == null) return;
		if (!Files.exists(file)) {
			save(); // create default setting.json
			return;
		}
		try {
			String content = Files.readString(file, StandardCharsets.UTF_8);
			JsonObject obj = JsonParser.parseString(content).getAsJsonObject();

			if (obj.has("backup") && obj.get("backup").isJsonObject()) {
				JsonObject b = obj.getAsJsonObject("backup");
				if (b.has("enabled")) this.backupEnabled = b.get("enabled").getAsBoolean();
				if (b.has("path")) this.backupPath = b.get("path").getAsString();
				if (b.has("max_backups")) this.maxBackups = b.get("max_backups").getAsInt();
			} else {
				if (obj.has("backup_enabled")) this.backupEnabled = obj.get("backup_enabled").getAsBoolean();
				if (obj.has("backup_path")) this.backupPath = obj.get("backup_path").getAsString();
				if (obj.has("max_backups")) this.maxBackups = obj.get("max_backups").getAsInt();
			}

			// NOTE: Nether/The End access is no longer a server-wide switch.
			// It is configured per world in that world's world.json
			// (see studio.timeandtime.claimmap.world.WorldConfig), so a world
			// like "find" can close its portals while the main world keeps them.
			LOGGER.info("[settings] Loaded setting.json: backup=[enabled={}, path={}, max={}]",
					backupEnabled, backupPath, maxBackups);
		} catch (Exception e) {
			LOGGER.warn("[settings] Could not read setting.json: {}, using defaults", e.getMessage());
		}
	}

	public void save() {
		if (file == null) return;
		try {
			Path parent = file.getParent();
			if (parent != null) Files.createDirectories(parent);
			JsonObject obj = new JsonObject();

			JsonObject b = new JsonObject();
			b.addProperty("enabled", backupEnabled);
			b.addProperty("path", backupPath);
			b.addProperty("max_backups", maxBackups);
			obj.add("backup", b);

			Files.writeString(file, GSON.toJson(obj), StandardCharsets.UTF_8);
			LOGGER.info("[settings] Saved default setting.json to {}", file);
		} catch (IOException e) {
			LOGGER.warn("[settings] Could not write setting.json: {}", e.getMessage());
		}
	}
}
