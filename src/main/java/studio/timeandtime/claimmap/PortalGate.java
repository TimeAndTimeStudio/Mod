package studio.timeandtime.claimmap;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityLevelChangeEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EndPortalBlock;
import net.minecraft.world.level.block.EndPortalFrameBlock;
import net.minecraft.world.level.block.NetherPortalBlock;
import net.minecraft.world.level.block.Portal;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import studio.timeandtime.claimmap.world.PortalRouting;
import studio.timeandtime.claimmap.world.WorldConfig;
import studio.timeandtime.claimmap.world.WorldDefinition;
import studio.timeandtime.claimmap.world.WorldManager;

/**
 * Enforces Nether/The End access per world.
 * <p>The main overworld uses the vanilla shared {@code minecraft:the_nether}
 * / {@code minecraft:the_end}, switched by {@code world/world.json}
 * ({@code "nether": true} / {@code "end": true}, see {@link WorldConfig}).
 * A managed world can own a separate pair of dimensions
 * ({@code timesmp:<name>_nether} / {@code timesmp:<name>_end}) switched by its
 * own {@code world.json}. Default is <b>closed</b> everywhere.
 * <p>If Nether is closed in a world:
 * <ul>
 *   <li>Cannot ignite obsidian with flint and steel / fire charge</li>
 *   <li>Nether portals do not transport players (entering)</li>
 * </ul>
 * <p>If The End is closed in a world:
 * <ul>
 *   <li>Cannot insert eye of ender into end portal frame</li>
 *   <li>End portals do not transport players (entering)</li>
 * </ul>
 * <p>Leaving the Nether/End through their exit portal is always allowed.
 * <p>The portal itself is stopped at {@code Entity#setAsInsidePortal} through
 * {@link studio.timeandtime.claimmap.mixin.PortalGateMixin}, so a closed
 * dimension never even starts the transition. The
 * {@link ServerEntityLevelChangeEvents} listener below remains as a safety net
 * for dimension changes that bypass the portal block.
 */
public final class PortalGate {
	private final WorldManager worldManager;

	/** The gate currently registered on this server; consulted by the mixin. */
	private static volatile PortalGate active;

	public PortalGate(WorldManager worldManager) {
		this.worldManager = worldManager;
	}

	public void register() {
		active = this;

		// 1. Block igniting obsidian or placing fire adjacent to obsidian if Nether is disabled
		UseBlockCallback.EVENT.register(this::onUseBlock);

		// 2. Safety net for dimension changes that bypass the portal block.
		//    Each world decides for itself: the main world uses world/world.json,
		//    a managed world uses its own world.json (and its own dimension).
		ServerEntityLevelChangeEvents.AFTER_PLAYER_CHANGE_LEVEL.register((player, origin, destination) -> {
			var destDim = destination.dimension();
			if (PortalRouting.isNetherDimension(destDim) && netherBlocked(origin)) {
				player.sendSystemMessage(Component.literal("§c[!] มิติเนเธอร์ (The Nether) ยังไม่เปิดให้บริการในโลกนี้"));
				returnPlayer(player, origin, destination);
			} else if (PortalRouting.isEndDimension(destDim) && endBlocked(origin)) {
				player.sendSystemMessage(Component.literal("§c[!] มิติแดนเดอะเอนด์ (The End) ยังไม่เปิดให้บริการในโลกนี้"));
				returnPlayer(player, origin, destination);
			}
		});
	}

	/** Sends a player back to where they came from after a blocked transition. */
	private static void returnPlayer(ServerPlayer player, ServerLevel origin, ServerLevel destination) {
		ServerLevel back = (origin != null && origin != destination) ? origin : destination.getServer().overworld();
		player.teleportTo(back, player.getX(), Math.max(back.getMinY() + 10, player.getY()), player.getZ(),
				java.util.Set.of(), player.getYRot(), player.getXRot(), true);
	}

	/**
	 * Called from {@code Entity#setAsInsidePortal} (see {@code PortalGateMixin}).
	 * Returns {@code true} when the portal must not be entered because its
	 * destination dimension is closed for the entity's current world.
	 */
	public static boolean shouldBlockPortal(Entity entity, Portal portal) {
		PortalGate gate = active;
		if (gate == null || entity == null || portal == null) return false;
		Level level = entity.level();
		if (level == null || level.isClientSide()) return false;
		if (portal instanceof NetherPortalBlock) {
			return gate.netherBlocked(level);
		}
		if (portal instanceof EndPortalBlock) {
			return gate.endBlocked(level);
		}
		return false;
	}

	/**
	 * Whether a Nether portal in {@code level} must be blocked.
	 * <ul>
	 *   <li>Inside the Nether (vanilla or a world's own): never blocked — this
	 *       is the exit portal, players must always be able to leave.</li>
	 *   <li>Main overworld: follows {@code world/world.json}.</li>
	 *   <li>A managed world: follows its own {@code world.json} and needs its
	 *       own {@code timesmp:<name>_nether} dimension.</li>
	 *   <li>Unknown dimension: closed.</li>
	 * </ul>
	 */
	private boolean netherBlocked(Level level) {
		if (level.dimension() == Level.NETHER || PortalRouting.isCustomNether(level.dimension())) return false;
		if (level.dimension() == Level.OVERWORLD) {
			WorldConfig cfg = masterConfig();
			return cfg != null && !cfg.netherEnabled();
		}
		WorldDefinition def = worldManager == null ? null : worldManager.definitionOf(level);
		if (def == null) return true;
		WorldConfig cfg = def.config();
		if (cfg == null || !cfg.netherEnabled()) return true;
		return !worldManager.ensureNether(def);
	}

	/**
	 * Whether an End portal in {@code level} must be blocked. Same rules as
	 * {@link #netherBlocked(Level)}; the End exit portal is never blocked.
	 */
	private boolean endBlocked(Level level) {
		if (level.dimension() == Level.END || PortalRouting.isCustomEnd(level.dimension())) return false;
		if (level.dimension() == Level.OVERWORLD) {
			WorldConfig cfg = masterConfig();
			return cfg != null && !cfg.endEnabled();
		}
		WorldDefinition def = worldManager == null ? null : worldManager.definitionOf(level);
		if (def == null) return true;
		WorldConfig cfg = def.config();
		if (cfg == null || !cfg.endEnabled()) return true;
		return !worldManager.ensureEnd(def);
	}

	/** Master switch for the main world lives in {@code world/world.json}. */
	private WorldConfig masterConfig() {
		return worldManager == null ? null : worldManager.mainWorldConfig();
	}

	private InteractionResult onUseBlock(Player player, Level level, InteractionHand hand, BlockHitResult hit) {
		if (level.isClientSide()) return InteractionResult.PASS;
		ItemStack stack = player.getItemInHand(hand);
		BlockPos pos = hit.getBlockPos();
		BlockState state = level.getBlockState(pos);

		// Check End Portal Frame
		if (endBlocked(level)) {
			if (state.is(Blocks.END_PORTAL_FRAME) && stack.is(Items.ENDER_EYE)) {
				if (!state.getValue(EndPortalFrameBlock.HAS_EYE)) {
					player.sendSystemMessage(Component.literal("§c[!] มิติแดนเดอะเอนด์ (The End) ยังไม่เปิดให้บริการในขณะนี้"));
					return InteractionResult.FAIL;
				}
			}
		}

		// Check Nether Portal Ignition (Flint & Steel or Fire Charge on Obsidian or adjacent)
		if (netherBlocked(level)) {
			boolean isIgniter = stack.is(Items.FLINT_AND_STEEL) || stack.is(Items.FIRE_CHARGE);
			if (isIgniter) {
				if (state.is(Blocks.OBSIDIAN)) {
					player.sendSystemMessage(Component.literal("§c[!] มิติเนเธอร์ (The Nether) ยังไม่เปิดให้บริการในขณะนี้"));
					return InteractionResult.FAIL;
				}
				BlockPos target = pos.relative(hit.getDirection());
				if (isNearObsidian(level, target)) {
					player.sendSystemMessage(Component.literal("§c[!] มิติเนเธอร์ (The Nether) ยังไม่เปิดให้บริการในขณะนี้"));
					return InteractionResult.FAIL;
				}
			}
		}

		return InteractionResult.PASS;
	}

	private boolean isNearObsidian(Level level, BlockPos pos) {
		for (Direction dir : Direction.values()) {
			if (level.getBlockState(pos.relative(dir)).is(Blocks.OBSIDIAN)) {
				return true;
			}
		}
		return false;
	}
}
