package studio.timeandtime.claimmap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Manages player saved homes persisted in {@code config/timesmp/homes.json}.
 *
 * <p>Homes are stored <b>per dimension</b>: the main world, the Nether, The End
 * and any managed world each have their own independent set of { home slots,
 * prices }. A {@code /sethome} run in the Nether only touches that player's
 * Nether homes; the overworld home is untouched.
 */
public class HomeManager {
	private static final Logger LOGGER = LoggerFactory.getLogger(HomeManager.class);
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Pattern SAFE_NAME = Pattern.compile("^[a-zA-Z0-9_-]{1,24}$");

	public static final int MAX_HOMES = 5;

	public static final String DIM_OVERWORLD = "minecraft:overworld";
	public static final String DIM_NETHER = "minecraft:the_nether";
	public static final String DIM_END = "minecraft:the_end";

	/** Overworld pricing: slot 1 free, then 1,000 / 4,000 / 8,000 / 10,000. */
	public static final long[] HOME_COSTS_OVERWORLD = {0L, 1000L, 4000L, 8000L, 10000L};
	/** Nether pricing: 5,000 / 7,000 / 10,000 / 12,000 / 15,000. */
	public static final long[] HOME_COSTS_NETHER = {5000L, 7000L, 10000L, 12000L, 15000L};
	/** The End pricing: 10,000 / 12,000 / 15,000 / 17,000 / 20,000. */
	public static final long[] HOME_COSTS_END = {10000L, 12000L, 15000L, 17000L, 20000L};

	/** Backwards-compatible alias for the overworld tiers. */
	public static final long[] HOME_COSTS = HOME_COSTS_OVERWORLD;

	public static class HomeEntry {
		public String name;
		public String world;
		public double x;
		public double y;
		public double z;
		public float yaw;
		public float pitch;
		public long createdAt;

		public HomeEntry() {}

		public HomeEntry(String name, String world, double x, double y, double z, float yaw, float pitch, long createdAt) {
			this.name = name;
			this.world = world;
			this.x = x;
			this.y = y;
			this.z = z;
			this.yaw = yaw;
			this.pitch = pitch;
			this.createdAt = createdAt;
		}
	}

	private final Path file;
	private final Object lock = new Object();
	// UUID string -> dimension id -> lower-case name -> HomeEntry
	private final Map<String, Map<String, Map<String, HomeEntry>>> data = new HashMap<>();

	public HomeManager(Path file) {
		this.file = file;
	}

	/** Dimension id of a level, e.g. {@code minecraft:the_nether}. */
	public static String dimensionId(Level level) {
		if (level == null) return DIM_OVERWORLD;
		return level.dimension().identifier().toString();
	}

	public static String normalizeDim(String world) {
		return (world == null || world.isBlank()) ? DIM_OVERWORLD : world;
	}

	public static String dimensionLabel(String dimensionId) {
		String dim = normalizeDim(dimensionId);
		return switch (dim) {
			case DIM_OVERWORLD -> "โลกหลัก";
			case DIM_NETHER -> "นรก (Nether)";
			case DIM_END -> "เดอะเอนด์ (The End)";
			case "timesmp:find" -> "โลก Find";
			case "timesmp:lobby" -> "Lobby";
			default -> dim;
		};
	}

	/** Price tiers for a dimension. */
	public static long[] costsFor(String dimensionId) {
		return switch (normalizeDim(dimensionId)) {
			case DIM_NETHER -> HOME_COSTS_NETHER;
			case DIM_END -> HOME_COSTS_END;
			default -> HOME_COSTS_OVERWORLD;
		};
	}

	/** Price of slot {@code index} (0-based) in the given dimension. */
	public static long costAt(String dimensionId, int index) {
		long[] costs = costsFor(dimensionId);
		if (costs.length == 0) return 0L;
		return (index >= 0 && index < costs.length) ? costs[index] : costs[costs.length - 1];
	}

	public void load() {
		synchronized (lock) {
			data.clear();
			if (!Files.exists(file)) return;
			try {
				String content = Files.readString(file, java.nio.charset.StandardCharsets.UTF_8);
				JsonElement rootEl = JsonParser.parseString(content);
				if (rootEl == null || !rootEl.isJsonObject()) return;
				JsonObject root = rootEl.getAsJsonObject();
				for (Map.Entry<String, JsonElement> userEntry : root.entrySet()) {
					if (!userEntry.getValue().isJsonObject()) continue;
					Map<String, Map<String, HomeEntry>> byDim = new LinkedHashMap<>();
					JsonObject level1 = userEntry.getValue().getAsJsonObject();
					for (Map.Entry<String, JsonElement> e : level1.entrySet()) {
						if (!e.getValue().isJsonObject()) continue;
						JsonObject value = e.getValue().getAsJsonObject();
						if (value.has("world")) {
							// Legacy format: uuid -> home name -> entry (flat).
							HomeEntry h = GSON.fromJson(value, HomeEntry.class);
							if (h == null) continue;
							String dim = normalizeDim(h.world);
							byDim.computeIfAbsent(dim, k -> new LinkedHashMap<>())
									.put(e.getKey().toLowerCase(Locale.ROOT), h);
						} else {
							// New format: uuid -> dimension -> home name -> entry.
							Map<String, HomeEntry> homes = new LinkedHashMap<>();
							for (Map.Entry<String, JsonElement> he : value.entrySet()) {
								if (!he.getValue().isJsonObject()) continue;
								HomeEntry h = GSON.fromJson(he.getValue(), HomeEntry.class);
								if (h != null) homes.put(he.getKey().toLowerCase(Locale.ROOT), h);
							}
							if (!homes.isEmpty()) byDim.put(normalizeDim(e.getKey()), homes);
						}
					}
					if (!byDim.isEmpty()) data.put(userEntry.getKey(), byDim);
				}
				LOGGER.info("[HomeManager] Loaded homes for {} players", data.size());
			} catch (Exception e) {
				LOGGER.error("[HomeManager] Failed to load homes from {}: {}", file, e.getMessage());
			}
		}
	}

	public void save() {
		synchronized (lock) {
			try {
				if (file.getParent() != null) Files.createDirectories(file.getParent());
				try (Writer w = Files.newBufferedWriter(file)) {
					GSON.toJson(data, w);
				}
			} catch (Exception e) {
				LOGGER.error("[HomeManager] Failed to save homes to {}: {}", file, e.getMessage());
			}
		}
	}

	public boolean isValidName(String name) {
		return name != null && SAFE_NAME.matcher(name).matches();
	}

	/** Homes for one player in one dimension. */
	public Map<String, HomeEntry> getHomes(UUID uuid, String dimensionId) {
		String dim = normalizeDim(dimensionId);
		synchronized (lock) {
			Map<String, Map<String, HomeEntry>> byDim = data.get(uuid.toString());
			if (byDim == null) return Collections.emptyMap();
			Map<String, HomeEntry> homes = byDim.get(dim);
			return homes == null ? Collections.emptyMap() : new LinkedHashMap<>(homes);
		}
	}

	/** Number of homes the player owns in a dimension. */
	public int homeCount(UUID uuid, String dimensionId) {
		if (uuid == null) return 0;
		String dim = normalizeDim(dimensionId);
		synchronized (lock) {
			Map<String, Map<String, HomeEntry>> byDim = data.get(uuid.toString());
			if (byDim == null) return 0;
			Map<String, HomeEntry> homes = byDim.get(dim);
			return homes == null ? 0 : homes.size();
		}
	}

	/**
	 * Cost in <b>whole eria</b> of the next new home in this dimension, based on
	 * how many homes the player already owns there.
	 */
	public long nextHomeCost(UUID uuid, String dimensionId, ClaimMapConfig config) {
		long[] costs = costsFor(dimensionId);
		int owned = homeCount(uuid, dimensionId);
		if (costs.length == 0) return 0L;
		if (owned <= 0) return costs[0];
		if (owned >= costs.length) return costs[costs.length - 1];
		return costs[owned];
	}

	/** Free homes the player still has left in this dimension (never negative). */
	public int freeHomesRemaining(UUID uuid, String dimensionId, ClaimMapConfig config) {
		long[] costs = costsFor(dimensionId);
		int free = 0;
		for (long c : costs) {
			if (c == 0L) free++;
			else break;
		}
		return Math.max(0, free - homeCount(uuid, dimensionId));
	}

	public HomeEntry getHome(UUID uuid, String dimensionId, String name) {
		if (name == null) return null;
		String dim = normalizeDim(dimensionId);
		synchronized (lock) {
			Map<String, Map<String, HomeEntry>> byDim = data.get(uuid.toString());
			if (byDim == null) return null;
			Map<String, HomeEntry> homes = byDim.get(dim);
			if (homes == null) return null;
			return homes.get(name.toLowerCase(Locale.ROOT));
		}
	}

	public boolean setHome(UUID uuid, String dimensionId, String name, ServerLevel level, Vec3 pos, float yaw, float pitch) {
		if (!isValidName(name)) return false;
		String dim = normalizeDim(dimensionId);
		String key = name.toLowerCase(Locale.ROOT);
		String worldId = level != null ? level.dimension().identifier().toString() : dim;
		HomeEntry entry = new HomeEntry(name, worldId, pos.x, pos.y, pos.z, yaw, pitch, System.currentTimeMillis());
		synchronized (lock) {
			Map<String, Map<String, HomeEntry>> byDim = data.computeIfAbsent(uuid.toString(), k -> new LinkedHashMap<>());
			Map<String, HomeEntry> userHomes = byDim.computeIfAbsent(dim, k -> new LinkedHashMap<>());
			if (!userHomes.containsKey(key) && userHomes.size() >= MAX_HOMES) {
				return false;
			}
			userHomes.put(key, entry);
			save();
			return true;
		}
	}

	public boolean deleteHome(UUID uuid, String dimensionId, String name) {
		if (name == null) return false;
		String dim = normalizeDim(dimensionId);
		String key = name.toLowerCase(Locale.ROOT);
		synchronized (lock) {
			Map<String, Map<String, HomeEntry>> byDim = data.get(uuid.toString());
			if (byDim == null) return false;
			Map<String, HomeEntry> userHomes = byDim.get(dim);
			if (userHomes == null) return false;
			HomeEntry removed = userHomes.remove(key);
			if (removed != null) {
				if (userHomes.isEmpty()) byDim.remove(dim);
				if (byDim.isEmpty()) data.remove(uuid.toString());
				save();
				return true;
			}
			return false;
		}
	}

	public void teleport(ServerPlayer player, HomeEntry home) {
		MinecraftServer srv = ClaimMap.getServer();
		if (srv == null) {
			player.sendSystemMessage(Component.literal("§c[Home] เซิร์ฟเวอร์ยังไม่พร้อม"));
			return;
		}
		ServerLevel targetLevel = null;
		Identifier loc = Identifier.tryParse(home.world);
		if (loc != null) {
			ResourceKey<Level> key = ResourceKey.create(Registries.DIMENSION, loc);
			targetLevel = srv.getLevel(key);
		}
		if (targetLevel == null) {
			targetLevel = srv.overworld();
		}

		TeleportTransition transition = new TeleportTransition(targetLevel,
				new Vec3(home.x, home.y, home.z),
				Vec3.ZERO, home.yaw, home.pitch, Set.of(), TeleportTransition.PLACE_PORTAL_TICKET);
		ServerPlayer moved = player.teleport(transition);
		if (moved != null) {
			ActionBar.send(moved, "§a[Home] วาร์ปมายังบ้าน §f" + home.name + "§a แล้ว");
		}
	}
}