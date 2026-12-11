package studio.timeandtime.claimmap.anticheat;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import studio.timeandtime.claimmap.ClaimMap;
import studio.timeandtime.claimmap.ClaimMapConfig;
import studio.timeandtime.claimmap.DiscordBridge;

import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server-side Anti-Cheat engine with VL accumulation, decay, soft-cancel /
 * rubberband, OP + Discord alerts, and automatic kick on threshold.
 */
public final class AntiCheatManager {
	/**
	 * Ping at or above this (ms) is treated as a lag spike: movement checks are
	 * skipped for that packet and a short grace is granted. Ping-aware tuning is
	 * always on (no config key); see {@link #reachAllowance(int)} and friends.
	 */
	private static final int HIGH_PING_MS = 500;

	private static Set<Block> rareOres() {
		return Set.of(Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE, Blocks.ANCIENT_DEBRIS);
	}

	private static Set<Block> baseStones() {
		return Set.of(Blocks.STONE, Blocks.DEEPSLATE, Blocks.NETHERRACK, Blocks.TUFF,
				Blocks.ANDESITE, Blocks.DIORITE, Blocks.GRANITE);
	}

	private final ClaimMapConfig config;
	private final ViolationStore store;
	private final Map<UUID, PlayerACData> players = new ConcurrentHashMap<>();
	private volatile DiscordBridge discord;

	public AntiCheatManager(ClaimMapConfig config, Path dir) {
		this.config = config;
		this.store = new ViolationStore(dir, 30);
	}

	public void attachDiscord(DiscordBridge discord) {
		this.discord = discord;
	}

	public ViolationStore store() {
		return store;
	}

	public PlayerACData data(UUID uuid) {
		return players.computeIfAbsent(uuid, k -> new PlayerACData());
	}

	public void grantGrace(UUID uuid, long durationMs) {
		if (uuid == null) return;
		data(uuid).grantGrace(System.currentTimeMillis(), durationMs);
	}

	public void clearVl(UUID uuid) {
		PlayerACData d = players.get(uuid);
		if (d != null) d.vl = 0;
	}

	public int vlOf(UUID uuid) {
		PlayerACData d = players.get(uuid);
		return d == null ? 0 : d.vl;
	}

	/** Periodic decay (1 VL every 15s of clean play) and offline cleanup. */
	public void tick(MinecraftServer server) {
		long now = System.currentTimeMillis();
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			PlayerACData d = players.get(p.getUUID());
			if (d == null || d.vl <= 0) continue;
			if (now - d.lastViolationMs >= 15_000L && now - d.lastDecayMs >= 15_000L) {
				d.vl = Math.max(0, d.vl - 1);
				d.lastDecayMs = now;
			}
		}
	}

	public void onPlayerQuit(UUID uuid) {
		players.remove(uuid);
	}

	private boolean isExempt(ServerPlayer player) {
		if (!config.antiCheatEnabled || "off".equalsIgnoreCase(config.antiCheatMode)) return true;
		if (player == null || player.isCreative() || player.isSpectator()) return true;
		return false;
	}

	// ---- Ping-aware tolerances ----------------------------------------------
	// Mobile links are jittery: a lag spike can inflate a measured distance by
	// several blocks before the server sees the next packet. Every geometric
	// tolerance grows a little with ping so honest high-ping players are not
	// flagged; a genuine cheat (far above any bonus) still is.

	/** Latency in ms, clamped to [0, 1000]. */
	private static int pingOf(ServerPlayer player) {
		int ping = player.connection.latency();
		if (ping < 0) return 0;
		return Math.min(ping, 1000);
	}

	/** Extra attack reach for lag (max +1.0 block). */
	static double reachAllowance(int pingMs) {
		return Math.min(1.0, pingMs / 250.0 * 0.35);
	}

	/** Extra block-break reach for lag (max +1.5 blocks). */
	static double reachBreakAllowance(int pingMs) {
		return Math.min(1.5, pingMs / 250.0 * 0.5);
	}

	/** Extra horizontal speed for lag (max +0.5 b/tick). */
	static double speedAllowance(int pingMs) {
		return Math.min(0.5, pingMs / 1000.0 * 1.2);
	}

	/** Extra upward jump for lag (max +0.8 block). */
	static double vclipAllowance(int pingMs) {
		return Math.min(0.8, pingMs / 1000.0 * 1.5);
	}

	/** Extra air ticks before the Fly check engages (max +10). */
	static int flyAirAllowance(int pingMs) {
		return pingMs / 100;
	}

	// ---- Movement & Packet Checks -------------------------------------------

	/** @return true if the movement packet should be cancelled/rubberbanded. */
	public boolean onMovePacket(ServerPlayer player, double x, double y, double z,
			float yaw, float pitch, boolean onGround, boolean hasPos, boolean hasRot) {
		if (isExempt(player)) return false;
		long now = System.currentTimeMillis();
		PlayerACData d = data(player.getUUID());
		int ping = pingOf(player);
		boolean lagSpike = ping >= HIGH_PING_MS;
		if (lagSpike) d.grantGrace(now, 2_000L);

		// 1. BadPackets (NaN / Infinity / invalid pitch)
		if ((hasPos && (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)))
				|| (hasRot && (!Float.isFinite(pitch) || !Float.isFinite(yaw) || Math.abs(pitch) > 90.05f))) {
			flag(player, "BadPackets", 10, "invalid coords/pitch", true);
			return true;
		}

		// 2. Timer check (rolling 2s window; normal = 40 pkt/2s, allow up to 54 for lag bursts;
		//    flag at most ONCE per 2s window so a single burst never snowballs into an instant kick).
		if (d.moveWindowStartMs == 0 || now - d.moveWindowStartMs >= 2_000L) {
			d.moveWindowStartMs = now;
			d.movePacketsInWindow = 1;
			d.timerFlaggedThisWindow = false;
		} else {
			d.movePacketsInWindow++;
			if (d.movePacketsInWindow > 75 && !d.timerFlaggedThisWindow && !d.inGrace(now)) {
				d.timerFlaggedThisWindow = true;
				flag(player, "Timer", 4, d.movePacketsInWindow + " pkt/2s", false);
			}
		}

		if (!hasPos) return false;
		String currentDim = player.level().dimension().toString();
		// Reset tracking on dimension change (e.g. lobby -> main, overworld -> nether)
		// so we NEVER compare coordinates across worlds or rubberband into the void!
		if (d.lastDimension == null || !d.lastDimension.equals(currentDim)) {
			d.lastDimension = currentDim;
			d.hasLastPos = true;
			d.lastX = x; d.lastY = y; d.lastZ = z;
			d.hasSafePos = false;
			d.safeDimension = null;
			d.speedStreak = 0;
			d.hoverStreak = 0;
			d.grantGrace(now, 3_000L);
			return false;
		}
		if (!d.hasLastPos) {
			d.hasLastPos = true;
			d.lastX = x; d.lastY = y; d.lastZ = z;
			if (onGround) {
				d.safeX = x; d.safeY = y; d.safeZ = z;
				d.safeDimension = currentDim;
				d.hasSafePos = true;
			}
			return false;
		}

		// If the server itself teleported the player (/home, /warp, /tp, respawn, ender pearl),
		// player.getX/Y/Z already jumped away from d.lastX/Y/Z — sync instead of flagging VClip!
		double serverJump = Math.hypot(player.getX() - d.lastX, player.getZ() - d.lastZ);
		double serverJumpY = Math.abs(player.getY() - d.lastY);
		if (serverJump > 8.0 || serverJumpY > 6.0) {
			d.lastX = player.getX();
			d.lastY = player.getY();
			d.lastZ = player.getZ();
			d.hasSafePos = false;
			d.safeDimension = null;
			d.speedStreak = 0;
			d.hoverStreak = 0;
			d.grantGrace(now, 2_000L);
			return false;
		}

		double dx = x - d.lastX;
		double dy = y - d.lastY;
		double dz = z - d.lastZ;
		double horiz = Math.hypot(dx, dz);

		// Grant brief grace on knockback / damage / riptide so legit physics bursts never flag.
		if (player.hurtTime > 0 || player.isAutoSpinAttack()) {
			d.grantGrace(now, 1_500L);
		}

		boolean skipPhysics = lagSpike
				|| d.inGrace(now)
				|| player.isFallFlying()
				|| player.isPassenger()
				|| player.isInWater()
				|| player.isInLava()
				|| player.onClimbable()
				|| player.getAbilities().mayfly
				|| player.hasEffect(MobEffects.LEVITATION)
				|| player.hasEffect(MobEffects.SLOW_FALLING);

		boolean cancel = false;
		if (!skipPhysics) {
			// 3. VClip / Impossible vertical jump
			if (dy > 2.2 + vclipAllowance(ping) && !player.hasEffect(MobEffects.JUMP_BOOST)) {
				cancel = flag(player, "VClip", 10, String.format("dy=%.2f", dy), true);
			}

			// 4. Speed check (generous survival cap + Speed potion + Ice/Soul blocks; requires 2 consecutive ticks)
			double maxHoriz = 1.15 + speedAllowance(ping);
			var speedEff = player.getEffect(MobEffects.SPEED);
			if (speedEff != null) maxHoriz += 0.35 * (speedEff.getAmplifier() + 1);
			Block under = player.level().getBlockState(player.blockPosition().below()).getBlock();
			if (under == Blocks.ICE || under == Blocks.PACKED_ICE || under == Blocks.BLUE_ICE
					|| under == Blocks.SOUL_SAND || under == Blocks.SOUL_SOIL) {
				maxHoriz += 0.65;
			}
			if (horiz > maxHoriz && horiz < 12.0) {
				d.speedStreak++;
				if (d.speedStreak >= 2) {
					cancel = flag(player, "Speed", 6, String.format("h=%.2f > %.2f", horiz, maxHoriz), true) || cancel;
				}
			} else {
				d.speedStreak = 0;
			}

			// 5. Fly / Hover check (requires sustained non-falling hover in mid-air)
			if (!onGround && !isNearGround(player)) {
				d.airTicks++;
				if (d.airTicks > 22 + flyAirAllowance(ping) && dy >= -0.01) {
					d.hoverStreak++;
					if (d.hoverStreak >= 5) {
						cancel = flag(player, "Fly", 7, String.format("air=%d dy=%.2f", d.airTicks, dy), true) || cancel;
						d.hoverStreak = 0;
					}
				} else {
					d.hoverStreak = 0;
				}
			} else {
				d.airTicks = 0;
				d.hoverStreak = 0;
				if (onGround && isNearGround(player)) {
					d.safeX = x; d.safeY = y; d.safeZ = z;
					d.safeDimension = currentDim;
					d.hasSafePos = true;
				}
			}
		} else {
			d.airTicks = 0;
			d.speedStreak = 0;
			d.hoverStreak = 0;
		}

		if (cancel && d.hasSafePos && currentDim.equals(d.safeDimension)
				&& d.safeY >= player.level().getMinY() && isEnforce()) {
			player.teleportTo(d.safeX, d.safeY, d.safeZ);
			d.grantGrace(now, 1_000L);
			return true;
		}

		d.lastX = x; d.lastY = y; d.lastZ = z;
		return false;
	}

	private static boolean isNearGround(ServerPlayer player) {
		AABB box = player.getBoundingBox().inflate(0.3, 0.0, 0.3).move(0, -0.5, 0);
		return !player.level().noCollision(player, box);
	}

	// ---- Combat Checks ------------------------------------------------------

	/** @return true if the attack should be cancelled. */
	public boolean onAttackEntity(ServerPlayer player, Entity target) {
		if (isExempt(player) || target == null) return false;
		long now = System.currentTimeMillis();
		PlayerACData d = data(player.getUUID());
		int ping = pingOf(player);

		// 1. Reach check (eye to closest point on target AABB; survival = 3.0, allow 3.85 for lag)
		Vec3 eye = player.getEyePosition();
		double dist = distanceToBox(eye, target.getBoundingBox().inflate(0.35));
		if (dist > 3.85 + reachAllowance(ping)) {
			if (flag(player, "Reach", 7, String.format("dist=%.2f", dist), true)) return true;
		}

		// 2. WallHit check (raycast eye -> bottom/center/top of target; only flag if ALL 3 rays hit full solid opaque cubes)
		AABB tb = target.getBoundingBox();
		Vec3[] targets = new Vec3[] {
				tb.getCenter(),
				new Vec3(tb.getCenter().x, tb.minY + 0.2, tb.getCenter().z),
				new Vec3(tb.getCenter().x, tb.maxY - 0.2, tb.getCenter().z)
		};
		BlockState blocking = null;
		boolean allBlocked = true;
		for (Vec3 pt : targets) {
			var hit = player.level().clip(new ClipContext(
					eye, pt, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
			if (hit.getType() != HitResult.Type.BLOCK || hit.getLocation().distanceTo(eye) + 0.35 >= eye.distanceTo(pt)) {
				allBlocked = false;
				break;
			}
			BlockState bs = player.level().getBlockState(hit.getBlockPos());
			if (!bs.isSolidRender() || !Block.isShapeFullBlock(bs.getOcclusionShape())) {
				allBlocked = false;
				break;
			}
			blocking = bs;
		}
		if (allBlocked && blocking != null) {
			if (flag(player, "WallHit", 8, "hit through " + blocking.getBlock().getName().getString(), true)) {
				return true;
			}
		}

		// 3. MultiAura check (attacking 2 different entities in the exact same tick)
		long tick = player.level().getGameTime();
		if (d.lastAttackTick == tick && d.lastTargetEntityId != -1 && d.lastTargetEntityId != target.getId()) {
			if (flag(player, "MultiAura", 8, "multi-target in 1 tick", true)) return true;
		}
		d.lastAttackTick = tick;
		d.lastTargetEntityId = target.getId();

		// 4. AutoClicker check (> 22 CPS in 1s window)
		if (d.clickWindowStartMs == 0 || now - d.clickWindowStartMs >= 1_000L) {
			d.clickWindowStartMs = now;
			d.clicksInWindow = 1;
		} else {
			d.clicksInWindow++;
			if (d.clicksInWindow > 22) {
				if (flag(player, "AutoClicker", 5, d.clicksInWindow + " CPS", true)) return true;
			}
		}
		return false;
	}

	// ---- World / Mining Checks ----------------------------------------------

	/** @return true if the block break action should be cancelled. */
	public boolean onBlockBreakAction(ServerPlayer player, ServerLevel level, BlockPos pos,
			ServerboundPlayerActionPacket.Action action) {
		if (isExempt(player) || pos == null) return false;
		PlayerACData d = data(player.getUUID());
		long now = System.currentTimeMillis();

		// Reach check on block interaction (> 5.6 blocks, plus a ping allowance)
		int ping = pingOf(player);
		double dist = player.getEyePosition().distanceTo(Vec3.atCenterOf(pos));
		if (dist > 5.6 + reachBreakAllowance(ping)) {
			return flag(player, "ReachBreak", 6, String.format("dist=%.2f", dist), true);
		}

		if (action == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK) {
			d.breakStartMs = now;
			d.breakStartPos = pos.immutable();
		} else if (action == ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK) {
			boolean samePos = d.breakStartPos != null && d.breakStartPos.equals(pos);
			d.breakStartPos = null;
			if (samePos && player.onGround()) {
				BlockState state = level.getBlockState(pos);
				float progressPerTick = state.getDestroyProgress(player, level, pos);
				if (progressPerTick > 0f && progressPerTick < 0.35f) {
					long expectedMs = (long) ((1.0f / progressPerTick) * 50.0f);
					long actualMs = now - d.breakStartMs;
					// Ignore <50ms (same-tick lag burst) and allow generous tolerance for ping jitter
					if (expectedMs > 600 && actualMs >= 50 && actualMs < (long) (expectedMs * 0.45)) {
						return flag(player, "FastBreak", 7,
								String.format("%dms < %dms", actualMs, expectedMs), true);
					}
				}
			}
		}
		return false;
	}

	public void onBlockBroken(ServerPlayer player, ServerLevel level, BlockPos pos, BlockState state) {
		if (isExempt(player) || state == null) return;
		PlayerACData d = data(player.getUUID());
		long tick = level.getGameTime();
		float progress = state.getDestroyProgress(player, level, pos);

		// Nuker check: breaking >= 3 non-instamine blocks in a single tick
		if (progress < 1.0f) {
			if (d.lastBreakTick == tick) {
				d.breaksThisTick++;
				if (d.breaksThisTick >= 3) {
					flag(player, "Nuker", 8, d.breaksThisTick + " breaks/tick", false);
				}
			} else {
				d.lastBreakTick = tick;
				d.breaksThisTick = 1;
			}
		}

		// MiningAnalytics (X-Ray behavior alert — alert only, never auto-kick)
		long now = System.currentTimeMillis();
		if (d.miningWindowStartMs == 0 || now - d.miningWindowStartMs > 15 * 60_000L) {
			d.miningWindowStartMs = now;
			d.rareOresMined = 0;
			d.stoneMined = 0;
		}
		Block b = state.getBlock();
		if (rareOres().contains(b)) {
			// Only count buried/tunnel-mined ores (>= 4 solid neighbors); ignore exposed cave ores
			int solidNeighbors = 0;
			if (level.getBlockState(pos.above()).isSolidRender()) solidNeighbors++;
			if (level.getBlockState(pos.below()).isSolidRender()) solidNeighbors++;
			if (level.getBlockState(pos.north()).isSolidRender()) solidNeighbors++;
			if (level.getBlockState(pos.south()).isSolidRender()) solidNeighbors++;
			if (level.getBlockState(pos.east()).isSolidRender()) solidNeighbors++;
			if (level.getBlockState(pos.west()).isSolidRender()) solidNeighbors++;
			if (solidNeighbors >= 4) d.rareOresMined++;
		} else if (baseStones().contains(b)) {
			d.stoneMined++;
		}

		if (d.rareOresMined >= 14 && (d.rareOresMined + d.stoneMined) >= 100) {
			double ratio = (double) d.rareOresMined / (d.rareOresMined + d.stoneMined);
			if (ratio > 0.25 && now - d.lastMiningAlertMs > 60_000L) {
				d.lastMiningAlertMs = now;
				String detail = String.format("rare=%d stone=%d (%.1f%%)", d.rareOresMined, d.stoneMined, ratio * 100);
				flag(player, "XRayRatio", 10, detail, false);
			}
		}
	}

	// ---- VL & Enforcement ---------------------------------------------------

	private boolean isEnforce() {
		return "enforce".equalsIgnoreCase(config.antiCheatMode);
	}

	private boolean flag(ServerPlayer player, String check, int weight, String detail, boolean canCancel) {
		long now = System.currentTimeMillis();
		PlayerACData d = data(player.getUUID());
		d.vl += weight;
		d.lastViolationMs = now;
		// Record the player's latency alongside the violation so ops can tell a
		// genuine cheat from a lag spike at a glance.
		detail = detail + " ping=" + pingOf(player) + "ms";

		boolean enforce = isEnforce();
		boolean shouldKick = enforce && d.vl >= Math.max(10, config.antiCheatKickVl);
		String action = shouldKick ? "kick" : (enforce && canCancel ? "cancel" : "monitor");

		store.append(new ViolationStore.Record(now, player.getUUID().toString(),
				player.getScoreboardName(), check, d.vl, action, detail));
		var ev = ClaimMap.events();
		if (ev != null) {
			ev.log("anticheat", shouldKick ? "KICK" : "VIOLATION", player.getScoreboardName(),
					player.getUUID().toString(), player.level().dimension().toString(),
					player.getBlockX(), player.getBlockY(), player.getBlockZ(),
					check + " VL=" + d.vl + " " + detail);
		}
		ClaimMap.LOGGER.warn("[anticheat] {} failed {} (VL={}, action={}): {}",
				player.getScoreboardName(), check, d.vl, action, detail);

		if (shouldKick) {
			notifyAlerts(player.getScoreboardName(), check, d.vl, detail, true);
			d.vl = 0;
			player.connection.disconnect(Component.literal(
					"§c[TimeSMP Anti-Cheat]\n§fตรวจพบพฤติกรรมผิดปกติ: §e" + check
							+ "\n§7(" + detail + ")"));
			return true;
		}

		if (d.vl >= 8 && now - d.lastAlertMs >= 30_000L) {
			d.lastAlertMs = now;
			notifyAlerts(player.getScoreboardName(), check, d.vl, detail, false);
		}
		return enforce && canCancel;
	}

	private void notifyAlerts(String playerName, String check, int vl, String detail, boolean kicked) {
		// Discord only: anti-cheat notices go to their own channel (falling back
		// to the main chat channel), never to in-game chat.
		DiscordBridge dc = this.discord;
		if (dc != null) {
			String dcMsg = kicked
					? "🚨 **[Anti-Cheat KICK]** `" + playerName + "` ถูกเตะออก (`" + check + "`, VL " + vl + " — " + detail + ")"
					: "⚠️ **[Anti-Cheat]** `" + playerName + "` น่าสงสัย `" + check + "` (VL " + vl + " — " + detail + ")";
			dc.sendAnticheat(dcMsg);
		}
	}

	/** Pure distance from point to AABB (unit-tested). */
	public static double distanceToBox(Vec3 p, AABB box) {
		double dx = Math.max(box.minX - p.x, Math.max(0.0, p.x - box.maxX));
		double dy = Math.max(box.minY - p.y, Math.max(0.0, p.y - box.maxY));
		double dz = Math.max(box.minZ - p.z, Math.max(0.0, p.z - box.maxZ));
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}
}
