package studio.timeandtime.claimmap.world;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.level.storage.WorldData;

import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.StandardCopyOption;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonElement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One world folder discovered under the server's {@code worlds/} directory.
 *
 * <p>The folder is a complete, independent Minecraft save. While it is loaded,
 * {@link #level} and {@link #storageAccess} are non-null and the world is part
 * of {@link net.minecraft.server.MinecraftServer#getAllLevels()}.
 */
public final class WorldDefinition {
	private final String name;
	private final String folderName;
	private final Path folder;
	private final ResourceKey<Level> dimensionKey;
	private final ResourceKey<Level> netherKey;
	private final ResourceKey<Level> endKey;

	volatile WorldState state = WorldState.DISCOVERED;
	volatile String error;
	volatile boolean present = true;
	volatile boolean commandAvailable;
	volatile String commandConflict;
	volatile long lastEmptyTick;
	volatile ServerLevel level;
	volatile ServerLevel netherLevel;
	volatile ServerLevel endLevel;
	volatile LevelStorageSource.LevelStorageAccess storageAccess;
	volatile WorldData worldData;
	volatile WorldConfig config;

	private static final Logger LOGGER = LoggerFactory.getLogger("timesmp-worlds");

	private final Map<UUID, SavedPos> savedPositions = new ConcurrentHashMap<>();
	private final Path positionsFile;

	WorldDefinition(String name, String folderName, Path folder, ResourceKey<Level> dimensionKey) {
		this.name = name;
		this.folderName = folderName;
		this.folder = folder;
		this.dimensionKey = dimensionKey;
		this.netherKey = PortalRouting.netherKey(name);
		this.endKey = PortalRouting.endKey(name);
		this.positionsFile = folder.resolve(".saved_positions.json");
		loadSavedPositions();
	}

	public SavedPos getSavedPosition(UUID uuid) {
		if (uuid == null) return null;
		return savedPositions.get(uuid);
	}

	public void recordPosition(UUID uuid, double x, double y, double z, float yaw, float pitch) {
		if (uuid == null) return;
		savedPositions.put(uuid, new SavedPos(x, y, z, yaw, pitch));
		saveSavedPositions();
	}

	public void clearSavedPosition(UUID uuid) {
		if (uuid != null && savedPositions.remove(uuid) != null) {
			saveSavedPositions();
		}
	}

	public void loadSavedPositions() {
		if (positionsFile == null) return;
		// Recover from the .bak if the live file was cut off mid-write, so an
		// uncontrolled crash cannot lose a world's saved positions.
		if (readSavedPositions(positionsFile)) return;
		Path backup = positionsBackup();
		if (backup != null && Files.exists(backup) && readSavedPositions(backup)) {
			LOGGER.warn("[worlds] Recovered saved positions for {} from {}", name, backup.getFileName());
		}
	}

	private boolean readSavedPositions(Path from) {
		if (from == null || !Files.exists(from)) return false;
		try {
			String json = Files.readString(from, StandardCharsets.UTF_8);
			JsonObject root = JsonParser.parseString(json).getAsJsonObject();
			for (Map.Entry<String, JsonElement> e : root.entrySet()) {
				if (!e.getValue().isJsonObject()) continue;
				JsonObject o = e.getValue().getAsJsonObject();
				UUID u = UUID.fromString(e.getKey());
				savedPositions.put(u, new SavedPos(
						o.get("x").getAsDouble(),
						o.get("y").getAsDouble(),
						o.get("z").getAsDouble(),
						o.has("yaw") ? o.get("yaw").getAsFloat() : 0f,
						o.has("pitch") ? o.get("pitch").getAsFloat() : 0f
				));
			}
			return true;
		} catch (Exception e) {
			LOGGER.warn("[worlds] Could not read saved positions for {} from {}: {}", name, from, e.getMessage());
			return false;
		}
	}

	private Path positionsBackup() {
		return positionsFile == null ? null : positionsFile.resolveSibling(positionsFile.getFileName() + ".bak");
	}

	public void saveSavedPositions() {
		if (positionsFile == null) return;
		try {
			JsonObject root = new JsonObject();
			for (Map.Entry<UUID, SavedPos> e : savedPositions.entrySet()) {
				JsonObject o = new JsonObject();
				o.addProperty("x", e.getValue().x());
				o.addProperty("y", e.getValue().y());
				o.addProperty("z", e.getValue().z());
				o.addProperty("yaw", e.getValue().yaw());
				o.addProperty("pitch", e.getValue().pitch());
				root.add(e.getKey().toString(), o);
			}
			// Write beside the file, keep a .bak of the previous copy, then move it
			// into place so a crash mid-write can never leave a half-written file.
			Path tmp = positionsFile.resolveSibling(positionsFile.getFileName() + ".tmp");
			Files.writeString(tmp, root.toString(), StandardCharsets.UTF_8);
			Path backup = positionsBackup();
			if (backup != null && Files.exists(positionsFile)) {
				try {
					Files.copy(positionsFile, backup, StandardCopyOption.REPLACE_EXISTING);
				} catch (Exception ignored) {
					// A missing backup is not fatal; the atomic move still protects the file.
				}
			}
			try {
				Files.move(tmp, positionsFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(tmp, positionsFile, StandardCopyOption.REPLACE_EXISTING);
			}
		} catch (Exception e) {
			LOGGER.warn("[worlds] Could not save positions for {}: {}", name, e.getMessage());
		}
	}

	public String name() {
		return name;
	}

	public String folderName() {
		return folderName;
	}

	public Path folder() {
		return folder;
	}

	public ResourceKey<Level> dimensionKey() {
		return dimensionKey;
	}

	public ResourceKey<Level> netherKey() {
		return netherKey;
	}

	public ResourceKey<Level> endKey() {
		return endKey;
	}

	public WorldState state() {
		return state;
	}

	public String error() {
		return error;
	}

	public boolean present() {
		return present;
	}

	public boolean commandAvailable() {
		return commandAvailable;
	}

	public String commandConflict() {
		return commandConflict;
	}

	public ServerLevel level() {
		return level;
	}

	/** The world's own Nether dimension, or {@code null} when closed/not loaded. */
	public ServerLevel netherLevel() {
		return netherLevel;
	}

	/** The world's own End dimension, or {@code null} when closed/not loaded. */
	public ServerLevel endLevel() {
		return endLevel;
	}

	public WorldConfig config() {
		return config;
	}

	public void reloadConfig() {
		this.config = WorldConfig.load(folder, name);
	}

	public boolean loaded() {
		return state == WorldState.LOADED && level != null;
	}
}
