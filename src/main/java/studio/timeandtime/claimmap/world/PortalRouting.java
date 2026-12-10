package studio.timeandtime.claimmap.world;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

/**
 * Dimension keys of the server's managed worlds.
 *
 * <p>Every managed world {@code <name>} lives in its own overworld-like
 * dimension {@code timesmp:<name>}. When a world enables its own Nether/End it
 * gets two extra dimensions:
 * <ul>
 *   <li>{@code timesmp:<name>_nether}</li>
 *   <li>{@code timesmp:<name>_end}</li>
 * </ul>
 *
 * The main world keeps using the vanilla shared {@code minecraft:the_nether}
 * and {@code minecraft:the_end}. {@link #netherDestination(ResourceKey)} and
 * {@link #endDestination(ResourceKey)} return {@code null} when vanilla should
 * handle the portal unchanged.
 */
public final class PortalRouting {
	public static final String NAMESPACE = "timesmp";
	public static final String NETHER_SUFFIX = "_nether";
	public static final String END_SUFFIX = "_end";

	private PortalRouting() {
	}

	public static ResourceKey<Level> overworldKey(String worldName) {
		return ResourceKey.create(Registries.DIMENSION,
				Identifier.fromNamespaceAndPath(NAMESPACE, worldName));
	}

	public static ResourceKey<Level> netherKey(String worldName) {
		return ResourceKey.create(Registries.DIMENSION,
				Identifier.fromNamespaceAndPath(NAMESPACE, worldName + NETHER_SUFFIX));
	}

	public static ResourceKey<Level> endKey(String worldName) {
		return ResourceKey.create(Registries.DIMENSION,
				Identifier.fromNamespaceAndPath(NAMESPACE, worldName + END_SUFFIX));
	}

	public static boolean isCustom(ResourceKey<Level> key) {
		return key != null && NAMESPACE.equals(key.identifier().getNamespace());
	}

	public static boolean isCustomNether(ResourceKey<Level> key) {
		return isCustom(key) && key.identifier().getPath().endsWith(NETHER_SUFFIX);
	}

	public static boolean isCustomEnd(ResourceKey<Level> key) {
		return isCustom(key) && key.identifier().getPath().endsWith(END_SUFFIX);
	}

	/** A managed world's overworld-like dimension ({@code timesmp:<name>}). */
	public static boolean isCustomOverworld(ResourceKey<Level> key) {
		return isCustom(key) && !isCustomNether(key) && !isCustomEnd(key);
	}

	public static boolean isNetherDimension(ResourceKey<Level> key) {
		return Level.NETHER.equals(key) || isCustomNether(key);
	}

	public static boolean isEndDimension(ResourceKey<Level> key) {
		return Level.END.equals(key) || isCustomEnd(key);
	}

	/** {@code timesmp:<name>_nether} → {@code name}; null for non-custom keys. */
	public static String worldName(ResourceKey<Level> key) {
		if (!isCustom(key)) return null;
		String path = key.identifier().getPath();
		if (path.endsWith(NETHER_SUFFIX)) return path.substring(0, path.length() - NETHER_SUFFIX.length());
		if (path.endsWith(END_SUFFIX)) return path.substring(0, path.length() - END_SUFFIX.length());
		return path;
	}

	/**
	 * Destination of a Nether portal for the given source dimension.
	 * {@code null} means "vanilla" (main overworld ↔ {@code minecraft:the_nether}).
	 */
	public static ResourceKey<Level> netherDestination(ResourceKey<Level> source) {
		if (source == null) return null;
		if (Level.NETHER.equals(source) || Level.OVERWORLD.equals(source)) return null;
		if (isCustomNether(source)) return overworldKey(worldName(source));
		if (isCustomOverworld(source)) return netherKey(worldName(source));
		return null;
	}

	/**
	 * Destination of an End portal for the given source dimension.
	 * {@code null} means "vanilla" (main overworld ↔ {@code minecraft:the_end}).
	 */
	public static ResourceKey<Level> endDestination(ResourceKey<Level> source) {
		if (source == null) return null;
		if (Level.END.equals(source) || Level.OVERWORLD.equals(source)) return null;
		if (isCustomEnd(source)) return overworldKey(worldName(source));
		if (isCustomOverworld(source)) return endKey(worldName(source));
		return null;
	}
}
