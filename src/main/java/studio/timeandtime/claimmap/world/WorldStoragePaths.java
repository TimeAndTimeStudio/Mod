package studio.timeandtime.claimmap.world;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.LevelStorageSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Marks the {@link LevelStorageSource.LevelStorageAccess} instances that belong
 * to a managed world folder, and remembers which world each access carries.
 *
 * <p>A managed save is a complete world at {@code worlds/<name>/}. Modern saves
 * keep their overworld chunks under {@code dimensions/minecraft/overworld};
 * older saves keep them in the folder root. Minecraft normally stores a
 * non-overworld dimension under {@code dimensions/<namespace>/<path>}; the
 * small mixin on {@code LevelStorageAccess.getDimensionPath} routes managed
 * saves to their own overworld data so the existing region files are used
 * instead of copied.
 *
 * <p>The same access is shared by a managed world and its own Nether/End
 * dimensions ({@code timesmp:<name>_nether} / {@code timesmp:<name>_end}).
 * Those dimensions are routed to their own folders by the mixin, so they never
 * write into the overworld region files.
 */
public final class WorldStoragePaths {
	private static final Map<LevelStorageSource.LevelStorageAccess, String> MANAGED =
			Collections.synchronizedMap(new IdentityHashMap<>());

	private WorldStoragePaths() {
	}

	public static void markManaged(LevelStorageSource.LevelStorageAccess access, String worldName) {
		if (access != null) MANAGED.put(access, worldName);
	}

	public static void unmarkManaged(LevelStorageSource.LevelStorageAccess access) {
		MANAGED.remove(access);
	}

	public static boolean isManaged(LevelStorageSource.LevelStorageAccess access) {
		return MANAGED.containsKey(access);
	}

	/** The managed world name for an access, or {@code null} for a normal save. */
	public static String managedWorldName(LevelStorageSource.LevelStorageAccess access) {
		return MANAGED.get(access);
	}

	/**
	 * Resolves the chunk folder for a managed world dimension, or {@code null}
	 * when the dimension is not one of the managed world's own dimensions.
	 *
	 * <p>Overworld-like dimensions ({@code timesmp:<name>}) use the save's
	 * overworld folder. The world's own Nether/End use the save's bundled
	 * {@code dimensions/minecraft/the_nether} / {@code the_end} folder when it
	 * exists (so an imported save keeps its existing terrain), otherwise the
	 * normal per-dimension path {@code dimensions/timesmp/<name>_nether|_end}.
	 */
	public static Path managedDimensionPath(
			LevelStorageSource.LevelStorageAccess access, String worldName,
			ResourceKey<Level> dimension) {
		String namespace = dimension.identifier().getNamespace();
		String path = dimension.identifier().getPath();
		if (!PortalRouting.NAMESPACE.equals(namespace) && !dimension.equals(Level.OVERWORLD)) {
			return null;
		}
		Path root = access.getLevelPath(LevelResource.ROOT);
		if (PortalRouting.NAMESPACE.equals(namespace) && path.equals(worldName + PortalRouting.NETHER_SUFFIX)) {
			Path nether = root.resolve("dimensions").resolve("minecraft").resolve("the_nether");
			return Files.isDirectory(nether) ? nether : null;
		}
		if (PortalRouting.NAMESPACE.equals(namespace) && path.equals(worldName + PortalRouting.END_SUFFIX)) {
			Path end = root.resolve("dimensions").resolve("minecraft").resolve("the_end");
			return Files.isDirectory(end) ? end : null;
		}
		if (dimension.equals(Level.OVERWORLD)
				|| (PortalRouting.NAMESPACE.equals(namespace) && path.equals(worldName))) {
			Path modernOverworld = root.resolve("dimensions")
					.resolve("minecraft")
					.resolve("overworld");
			return Files.isDirectory(modernOverworld) ? modernOverworld : root;
		}
		return null;
	}
}
