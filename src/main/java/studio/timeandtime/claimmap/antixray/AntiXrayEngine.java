package studio.timeandtime.claimmap.antixray;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import studio.timeandtime.claimmap.ClaimMapConfig;

/**
 * Server-side Anti-Xray engine (Mode 1: hide ores, Mode 2: hide + fake ores).
 *
 * <p>Always operates on a copy of {@link LevelChunkSection} during packet
 * serialization; never mutates the live {@link LevelChunk} in memory, so it is
 * completely safe with C2ME, Lithium, and world saving.
 */
public final class AntiXrayEngine {
	private volatile AntiXrayPalette palette;
	private final ClaimMapConfig config;

	public AntiXrayEngine(ClaimMapConfig config) {
		this.config = config;
	}

	public void initPalette() {
		this.palette = new AntiXrayPalette();
	}

	public boolean isActiveFor(LevelChunk chunk) {
		if (!config.antiXrayEnabled || config.antiXrayMode <= 0 || palette == null || chunk == null) {
			return false;
		}
		Level level = chunk.getLevel();
		if (level == null) return false;
		String dim = level.dimension().toString();
		// Never obfuscate void/lobby or The End (no ores there).
		if (dim.contains("lobby") || dim.contains("the_end")) return false;
		return true;
	}

	public LevelChunkSection obfuscateSection(LevelChunk chunk, LevelChunkSection section, int sectionIndex) {
		AntiXrayPalette pal = this.palette;
		if (pal == null || !isActiveFor(chunk) || section == null || section.hasOnlyAir()) {
			return section;
		}
		Level level = chunk.getLevel();
		boolean isNether = level.dimension() == Level.NETHER;
		int minSectionY = chunk.getMinSectionY();
		int sectionBottomY = (minSectionY + sectionIndex) << 4;
		if (!isNether && sectionBottomY > config.antiXrayMaxY) {
			return section;
		}

		int mode = config.antiXrayMode;
		boolean hideChests = config.antiXrayHideChests;
		if (!section.maybeHas(s -> pal.isHidden(s, hideChests) || (mode >= 2 && pal.isReplaceableBase(s)))) {
			return section;
		}

		LevelChunkSection[] allSections = chunk.getSections();
		ChunkSource source = level.getChunkSource();
		int cx = chunk.getPos().x();
		int cz = chunk.getPos().z();
		LevelChunk north = source.getChunkNow(cx, cz - 1);
		LevelChunk south = source.getChunkNow(cx, cz + 1);
		LevelChunk west = source.getChunkNow(cx - 1, cz);
		LevelChunk east = source.getChunkNow(cx + 1, cz);

		LevelChunkSection below = sectionIndex > 0 ? allSections[sectionIndex - 1] : null;
		LevelChunkSection above = sectionIndex + 1 < allSections.length ? allSections[sectionIndex + 1] : null;

		int maxLocalY = isNether ? 15 : Math.min(15, config.antiXrayMaxY - sectionBottomY);
		int density = Math.max(5, Math.min(40, config.antiXrayFakeDensity));
		LevelChunkSection copy = null;

		for (int ly = 0; ly <= maxLocalY; ly++) {
			int wy = sectionBottomY + ly;
			for (int lz = 0; lz < 16; lz++) {
				int wz = (cz << 4) + lz;
				for (int lx = 0; lx < 16; lx++) {
					BlockState state = section.getBlockState(lx, ly, lz);
					boolean hidden = pal.isHidden(state, hideChests);
					boolean replaceable = mode >= 2 && !hidden && pal.isReplaceableBase(state);
					if (!hidden && !replaceable) continue;

					if (!allSixNeighborsOpaque(pal, section, below, above, north, south, west, east,
							sectionIndex, lx, ly, lz)) {
						continue;
					}

					int wx = (cx << 4) + lx;
					BlockState replacement;
					if (mode >= 2) {
						int h = mixHash(wx, wy, wz);
						if (hidden || Math.floorMod(h, 100) < density) {
							replacement = pal.fakeOre(isNether, wy, h >>> 8);
						} else {
							continue;
						}
					} else {
						replacement = pal.baseStone(isNether, wy);
					}

					if (copy == null) copy = section.copy();
					// Write directly into the copied PalettedContainer to bypass LevelChunkSection.setBlockState
					// mixins (e.g. Lithium's RandomTickingSectionData) which are not initialized on section copies.
					copy.getStates().set(lx, ly, lz, replacement);
				}
			}
		}
		return copy != null ? copy : section;
	}

	public boolean shouldHideBlockEntity(LevelChunk chunk, BlockPos pos) {
		AntiXrayPalette pal = this.palette;
		if (pal == null || !config.antiXrayHideChests || !isActiveFor(chunk)) return false;
		BlockState state = chunk.getBlockState(pos);
		if (!pal.isContainer(state)) return false;
		Level level = chunk.getLevel();
		return pal.isOpaque(level.getBlockState(pos.above()))
				&& pal.isOpaque(level.getBlockState(pos.below()))
				&& pal.isOpaque(level.getBlockState(pos.north()))
				&& pal.isOpaque(level.getBlockState(pos.south()))
				&& pal.isOpaque(level.getBlockState(pos.east()))
				&& pal.isOpaque(level.getBlockState(pos.west()));
	}

	private static boolean allSixNeighborsOpaque(
			AntiXrayPalette pal,
			LevelChunkSection sec, LevelChunkSection below, LevelChunkSection above,
			LevelChunk north, LevelChunk south, LevelChunk west, LevelChunk east,
			int sectionIndex, int x, int y, int z) {
		// Y-
		if (y > 0) {
			if (!pal.isOpaque(sec.getBlockState(x, y - 1, z))) return false;
		} else if (below != null && !below.hasOnlyAir()) {
			if (!pal.isOpaque(below.getBlockState(x, 15, z))) return false;
		} else {
			return false;
		}
		// Y+
		if (y < 15) {
			if (!pal.isOpaque(sec.getBlockState(x, y + 1, z))) return false;
		} else if (above != null && !above.hasOnlyAir()) {
			if (!pal.isOpaque(above.getBlockState(x, 0, z))) return false;
		} else {
			return false;
		}
		// X-
		if (x > 0) {
			if (!pal.isOpaque(sec.getBlockState(x - 1, y, z))) return false;
		} else if (west != null) {
			LevelChunkSection ws = west.getSections()[sectionIndex];
			if (ws == null || ws.hasOnlyAir() || !pal.isOpaque(ws.getBlockState(15, y, z))) return false;
		} else {
			return false;
		}
		// X+
		if (x < 15) {
			if (!pal.isOpaque(sec.getBlockState(x + 1, y, z))) return false;
		} else if (east != null) {
			LevelChunkSection es = east.getSections()[sectionIndex];
			if (es == null || es.hasOnlyAir() || !pal.isOpaque(es.getBlockState(0, y, z))) return false;
		} else {
			return false;
		}
		// Z-
		if (z > 0) {
			if (!pal.isOpaque(sec.getBlockState(x, y, z - 1))) return false;
		} else if (north != null) {
			LevelChunkSection ns = north.getSections()[sectionIndex];
			if (ns == null || ns.hasOnlyAir() || !pal.isOpaque(ns.getBlockState(x, y, 15))) return false;
		} else {
			return false;
		}
		// Z+
		if (z < 15) {
			if (!pal.isOpaque(sec.getBlockState(x, y, z + 1))) return false;
		} else if (south != null) {
			LevelChunkSection ss = south.getSections()[sectionIndex];
			if (ss == null || ss.hasOnlyAir() || !pal.isOpaque(ss.getBlockState(x, y, 0))) return false;
		} else {
			return false;
		}
		return true;
	}

	/** Pure deterministic coordinate hash (unit-tested). */
	public static int mixHash(int x, int y, int z) {
		int h = x * 73856093 ^ y * 19349663 ^ z * 83492791;
		h ^= (h >>> 16);
		h *= 0x7feb352d;
		h ^= (h >>> 15);
		return h;
	}
}
