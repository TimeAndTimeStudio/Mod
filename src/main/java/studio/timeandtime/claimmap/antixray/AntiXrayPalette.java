package studio.timeandtime.claimmap.antixray;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Set;

/**
 * Precomputed O(1) lookup tables over {@link Block#BLOCK_STATE_REGISTRY} for
 * zero-allocation chunk packet obfuscation.
 */
public final class AntiXrayPalette {
	private static final Set<Block> HIDDEN_ORES = Set.of(
			Blocks.COAL_ORE, Blocks.DEEPSLATE_COAL_ORE,
			Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE,
			Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE,
			Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE,
			Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE,
			Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE,
			Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE,
			Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE,
			Blocks.NETHER_GOLD_ORE, Blocks.NETHER_QUARTZ_ORE, Blocks.ANCIENT_DEBRIS,
			Blocks.RAW_IRON_BLOCK, Blocks.RAW_COPPER_BLOCK, Blocks.RAW_GOLD_BLOCK,
			Blocks.AMETHYST_BLOCK, Blocks.BUDDING_AMETHYST
	);

	private static final Set<Block> HIDDEN_CONTAINERS = Set.of(
			Blocks.CHEST, Blocks.TRAPPED_CHEST, Blocks.BARREL,
			Blocks.ENDER_CHEST, Blocks.SPAWNER, Blocks.TRIAL_SPAWNER,
			Blocks.VAULT, Blocks.SHULKER_BOX
	);

	private static final Set<Block> REPLACEABLE_BASE = Set.of(
			Blocks.STONE, Blocks.DEEPSLATE, Blocks.NETHERRACK,
			Blocks.TUFF, Blocks.ANDESITE, Blocks.DIORITE, Blocks.GRANITE,
			Blocks.DIRT, Blocks.GRAVEL, Blocks.BLACKSTONE, Blocks.BASALT
	);

	private final boolean[] hiddenOre;
	private final boolean[] hiddenContainer;
	private final boolean[] replaceableBase;
	private final boolean[] opaqueOccluder;

	private final BlockState[] overworldStoneFakes;
	private final BlockState[] overworldDeepslateFakes;
	private final BlockState[] netherFakes;

	private final BlockState stone;
	private final BlockState deepslate;
	private final BlockState netherrack;

	public AntiXrayPalette() {
		int size = Block.BLOCK_STATE_REGISTRY.size();
		this.hiddenOre = new boolean[size];
		this.hiddenContainer = new boolean[size];
		this.replaceableBase = new boolean[size];
		this.opaqueOccluder = new boolean[size];

		for (int id = 0; id < size; id++) {
			BlockState state = Block.BLOCK_STATE_REGISTRY.byId(id);
			if (state == null) continue;
			Block block = state.getBlock();
			if (HIDDEN_ORES.contains(block)) hiddenOre[id] = true;
			if (HIDDEN_CONTAINERS.contains(block)) hiddenContainer[id] = true;
			if (REPLACEABLE_BASE.contains(block)) replaceableBase[id] = true;
			if (!state.isAir() && state.isSolidRender() && state.canOcclude()
					&& state.getFluidState().isEmpty()
					&& Block.isShapeFullBlock(state.getOcclusionShape())
					&& !HIDDEN_CONTAINERS.contains(block)) {
				opaqueOccluder[id] = true;
			}
		}

		this.stone = Blocks.STONE.defaultBlockState();
		this.deepslate = Blocks.DEEPSLATE.defaultBlockState();
		this.netherrack = Blocks.NETHERRACK.defaultBlockState();

		this.overworldStoneFakes = new BlockState[] {
				Blocks.DIAMOND_ORE.defaultBlockState(),
				Blocks.IRON_ORE.defaultBlockState(),
				Blocks.GOLD_ORE.defaultBlockState(),
				Blocks.COAL_ORE.defaultBlockState(),
				Blocks.COPPER_ORE.defaultBlockState(),
				Blocks.REDSTONE_ORE.defaultBlockState(),
				Blocks.LAPIS_ORE.defaultBlockState(),
				Blocks.EMERALD_ORE.defaultBlockState()
		};
		this.overworldDeepslateFakes = new BlockState[] {
				Blocks.DEEPSLATE_DIAMOND_ORE.defaultBlockState(),
				Blocks.DEEPSLATE_IRON_ORE.defaultBlockState(),
				Blocks.DEEPSLATE_GOLD_ORE.defaultBlockState(),
				Blocks.DEEPSLATE_REDSTONE_ORE.defaultBlockState(),
				Blocks.DEEPSLATE_LAPIS_ORE.defaultBlockState(),
				Blocks.DEEPSLATE_EMERALD_ORE.defaultBlockState(),
				Blocks.DEEPSLATE_COPPER_ORE.defaultBlockState(),
				Blocks.DEEPSLATE_COAL_ORE.defaultBlockState()
		};
		this.netherFakes = new BlockState[] {
				Blocks.ANCIENT_DEBRIS.defaultBlockState(),
				Blocks.NETHER_GOLD_ORE.defaultBlockState(),
				Blocks.NETHER_QUARTZ_ORE.defaultBlockState()
		};
	}

	public boolean isHidden(BlockState state, boolean includeContainers) {
		int id = Block.getId(state);
		if (id < 0 || id >= hiddenOre.length) return false;
		return hiddenOre[id] || (includeContainers && hiddenContainer[id]);
	}

	public boolean isContainer(BlockState state) {
		int id = Block.getId(state);
		return id >= 0 && id < hiddenContainer.length && hiddenContainer[id];
	}

	public boolean isReplaceableBase(BlockState state) {
		int id = Block.getId(state);
		return id >= 0 && id < replaceableBase.length && replaceableBase[id];
	}

	public boolean isOpaque(BlockState state) {
		int id = Block.getId(state);
		return id >= 0 && id < opaqueOccluder.length && opaqueOccluder[id];
	}

	public BlockState baseStone(boolean isNether, int worldY) {
		if (isNether) return netherrack;
		return worldY < 0 ? deepslate : stone;
	}

	public BlockState fakeOre(boolean isNether, int worldY, int hash) {
		BlockState[] pool = isNether ? netherFakes : (worldY < 0 ? overworldDeepslateFakes : overworldStoneFakes);
		return pool[Math.floorMod(hash, pool.length)];
	}
}
