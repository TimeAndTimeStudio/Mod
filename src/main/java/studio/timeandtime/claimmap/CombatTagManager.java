package studio.timeandtime.claimmap;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Combat tagging (combat-log). A player who takes real damage in Survival or
 * Adventure is "in combat" for {@link ClaimMapConfig#combatTagSeconds} seconds —
 * by default only when another player hit them ({@code combatTagPvpOnly}). While tagged, leaving the
 * fight — disconnecting, or changing dimension (which covers {@code /home},
 * {@code /tpa}, the world commands and nether/end portals) — kills them.
 */
public final class CombatTagManager {

	private final ClaimMapConfig config;
	/** Player -> epoch ms the tag expires. */
	private final Map<UUID, Long> combatUntil = new ConcurrentHashMap<>();
	/** Player -> the last whole-second value shown, so the bar changes once a second. */
	private final Map<UUID, Long> lastShown = new ConcurrentHashMap<>();
	/**
	 * Player -> epoch ms a portal-exempt level change is still valid for. Set by
	 * {@code CombatPortalEscapeMixin} just before vanilla moves a player through
	 * a Nether/End portal, consumed by the next escape check.
	 */
	private final Map<UUID, Long> levelChangeExemptUntil = new ConcurrentHashMap<>();
	/** How long a portal exemption stays valid after the portal trip starts. */
	private static final long EXEMPTION_WINDOW_MS = 5000L;

	public CombatTagManager(ClaimMapConfig config) {
		this.config = config;
	}

	private boolean enabled() {
		return config.combatTagEnabled;
	}

	private long durationMs() {
		return Math.max(1, config.combatTagSeconds) * 1000L;
	}

	/**
	 * Whether damage from this source should tag the victim. With
	 * {@link ClaimMapConfig#combatTagPvpOnly} (the default) only another player's
	 * hit counts, so a creeper or a fall never puts anyone in combat.
	 */
	public boolean shouldTag(net.minecraft.world.damagesource.DamageSource source) {
		if (!enabled() || source == null) return false;
		if (!config.combatTagPvpOnly) return true;
		return source.getEntity() instanceof ServerPlayer;
	}

	/** True while {@code player} is tagged. */
	public boolean inCombat(UUID player) {
		if (player == null || !enabled()) return false;
		Long until = combatUntil.get(player);
		return until != null && until > System.currentTimeMillis();
	}

	/** Tags the victim (and the attacker, when there is one) after real damage lands. */
	public void mark(UUID victim, UUID attacker) {
		if (!enabled()) return;
		long until = System.currentTimeMillis() + durationMs();
		if (victim != null) combatUntil.put(victim, until);
		if (attacker != null) combatUntil.put(attacker, until);
	}

	/** Drops a player's tag (death, safety reached, disconnect handled elsewhere). */
	public void clear(UUID player) {
		if (player == null) return;
		combatUntil.remove(player);
		lastShown.remove(player);
	}

	/** Per-tick: count down, show the remaining seconds, and clear finished tags. */
	public void tick(MinecraftServer server) {
		if (!enabled()) {
			if (!combatUntil.isEmpty()) {
				combatUntil.clear();
				lastShown.clear();
			}
			return;
		}
		// Nobody tagged: no list copy, no loop. The common case on a calm server.
		if (combatUntil.isEmpty()) {
			lastShown.clear();
			return;
		}
		long now = System.currentTimeMillis();
		for (ServerPlayer player : java.util.List.copyOf(server.getPlayerList().getPlayers())) {
			UUID id = player.getUUID();
			Long until = combatUntil.get(id);
			if (until == null) continue;
			if (until <= now) {
				clear(id);
				ActionBar.send(player, "§a[Combat] ปลอดภัยแล้ว — ออกจากสถานะต่อสู้");
				NotifySounds.teleportSuccess(player);
				continue;
			}
			long seconds = (until - now + 999L) / 1000L;
			Long shown = lastShown.put(id, seconds);
			if (shown == null || shown != seconds) {
				ActionBar.send(player, "§c[Combat] ห้ามออก/เปลี่ยนมิติ §e" + seconds
						+ "§c วิ §7" + bar(seconds));
				// The bar changes once a second; chirp on the same edge so the
				// countdown is audible (the final ten seconds only).
				NotifySounds.combatCountdown(player, seconds);
			}
		}
	}

	/**
	 * Kills a tagged player who tried to leave the fight.
	 *
	 * <p>The disconnect event is fired on the Netty network thread, and vanilla
	 * removes the player from the world immediately after the event returns
	 * ({@code ServerGamePacketListenerImpl#onDisconnect} → {@code PlayerList#remove}).
	 * Dying spawns the dropped items as entities and c2me refuses entity spawns
	 * off the server thread ("Async entity load"), so the kill must run on the
	 * server thread <em>before</em> that removal. We therefore submit the kill
	 * and wait for it, which lets the server thread execute it at the next task
	 * drain while the player is still valid. If the server thread cannot run it
	 * in time, fall back to dropping the (already copied) inventory at the logout
	 * position, so a logger can never keep their items.
	 */
	public void killIfTagged(ServerPlayer player, String reason) {
		if (player == null || !inCombat(player.getUUID())) return;
		doKill(player, reason, true);
	}

	/**
	 * Kills a combat-tagged player who tried to change world, with <b>no</b>
	 * escape from the death penalty.
	 *
	 * <p>This is the same penalty as {@link #killIfTagged(ServerPlayer, String)},
	 * except a Totem of Undying cannot absorb it. In combat the totem is the
	 * escape tool of choice: keep one in the offhand, run through a portal or run
	 * {@code /find}, and a normal damage hit is eaten for free. Whoever leaves a
	 * fight leaves it dead — the only way out of the tag is to survive
	 * {@link ClaimMapConfig#combatTagSeconds} or to die.
	 *
	 * <p>The event fires after the level switch is committed, so the player
	 * entity already belongs to the destination level; the kill therefore still
	 * runs against a live entity with its inventory intact, and the death drops
	 * happen in the destination world.
	 */
	public void killIfTaggedEscape(ServerPlayer player, String reason) {
		if (player == null || !inCombat(player.getUUID())) return;
		// A plain portal walk is exempt (see exemptNextLevelChange): the tag
		// keeps counting down, but the level change itself is not punished.
		if (consumeLevelChangeExemption(player.getUUID())) {
			ClaimMap.LOGGER.info("[Combat] {} ผ่านประตูระหว่างต่อสู้ — ไม่ลงโทษ (แท็กยังนับต่อ)",
					player.getScoreboardName());
			return;
		}
		doKill(player, reason, false);
	}

	/**
	 * Marks the player's next level change as portal travel, not an escape.
	 *
	 * <p>Set by {@code CombatPortalEscapeMixin} right before vanillla moves a
	 * player through a Nether/End portal. One flag is one teleport: it is
	 * consumed by the next {@link #killIfTaggedEscape(ServerPlayer, String)}, so
	 * a command teleport later in the same fight is still punished.
	 */
	public void exemptNextLevelChange(UUID player) {
		if (player == null) return;
		levelChangeExemptUntil.put(player, System.currentTimeMillis() + EXEMPTION_WINDOW_MS);
	}

	private boolean consumeLevelChangeExemption(UUID player) {
		if (player == null) return false;
		Long until = levelChangeExemptUntil.remove(player);
		return until != null && until > System.currentTimeMillis();
	}

	/**
	 * Kills a player directly, ignoring whether they are currently combat-tagged.
	 *
	 * <p>The duel system uses this to enforce "leaving mid-duel = loss + death"
	 * even during the 30s preparation window, when a player has not yet been hit
	 * and therefore has no combat tag. Everything else (dropping loot, the
	 * server-thread kill and the logout fallback) is identical to
	 * {@link #killIfTagged(ServerPlayer, String)}.
	 */
	public void killNow(ServerPlayer player, String reason) {
		if (player == null) return;
		doKill(player, reason, false);
	}

	private void doKill(ServerPlayer player, String reason) {
		doKill(player, reason, false);
	}

	private void doKill(ServerPlayer player, String reason, boolean totemMaySave) {
		clear(player.getUUID());
		MinecraftServer server = player.level().getServer();
		if (server == null) return;

		if (server.isSameThread()) {
			performKill(player, reason, totemMaySave);
			return;
		}

		// Snapshot before waiting: removal may clear the inventory in the meantime.
		List<ItemStack> loot = new ArrayList<>();
		var inventory = player.getInventory();
		for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
			ItemStack stack = inventory.getItem(slot);
			if (!stack.isEmpty()) loot.add(stack.copy());
		}
		ServerLevel level = (ServerLevel) player.level();
		BlockPos dropPos = player.blockPosition();
		String name = player.getScoreboardName();

		try {
			server.submit(() -> performKill(player, reason, totemMaySave)).get(3, TimeUnit.SECONDS);
		} catch (Exception e) {
			if (e instanceof InterruptedException) Thread.currentThread().interrupt();
			ClaimMap.LOGGER.warn("[Combat] Could not run the kill on the server thread for {} ({}); dropping loot at logout instead",
					name, e.toString());
			server.execute(() -> dropAtLogout(player, level, dropPos, name, reason, loot));
		}
	}

	/** Runs on the server thread while the player is still in the world. */
	private void performKill(ServerPlayer player, String reason, boolean totemMaySave) {
		if (player.isRemoved() || !player.isAlive()) return;
		// The 30s spawn protection (and the lobby) cancel generic damage, so a
		// freshly joined/respawned logger would shrug off the penalty; drop it.
		WorldSpawnProtection protection = ClaimMap.instance() == null ? null : ClaimMap.instance().spawnProtection();
		if (protection != null) protection.clearProtection(player);
		notifyCombatLog(player.getScoreboardName(), reason);
		applyLethalHit(player, reason, totemMaySave);
	}

	/**
	 * Applies the logout penalty itself.
	 *
	 * <p>A normal damage hit is used first, so a Totem of Undying in either hand
	 * works exactly as it does everywhere else. It used to be
	 * {@code setHealth(0) + die()}, which is the death transition itself and
	 * skips {@code LivingEntity#hurtServer} — and with it
	 * {@code checkTotemDeathProtection} — so the totem was consumed for nothing
	 * and the player died anyway.
	 *
	 * <p>The direct {@code die()} is still needed for a player who is mid
	 * dimension change (the Nether/End portal case): {@code ServerPlayer
	 * #isInvulnerableTo} vetoes every hit until the client loaded the new
	 * dimension, so damage would silently do nothing and the logger would walk
	 * out of the portal alive. In that state a totem must not resurrect them
	 * either — they are escaping, not fighting.
	 */
	private void applyLethalHit(ServerPlayer player, String reason, boolean totemMaySave) {
		boolean vetoed = player.isChangingDimension()
				|| (player.connection != null && !player.connection.hasClientLoaded());
		CombatKillPolicy.Step step = CombatKillPolicy.step(
				!player.isRemoved() && player.isAlive(), vetoed, totemMaySave);
		if (step == CombatKillPolicy.Step.SKIP) return;

		if (step == CombatKillPolicy.Step.HURT) {
			// GENERIC (not GENERIC_KILL): it respects armour like any other hit
			// but still passes through spawn protection, and it can be absorbed
			// by a totem. The damage is far above any survivable amount, so only
			// a totem can save the player.
			net.minecraft.server.level.ServerLevel level = (net.minecraft.server.level.ServerLevel) player.level();
			boolean hit = player.hurtServer(level, player.damageSources().generic(),
					CombatKillPolicy.lethalDamage());
			if (hit && CombatKillPolicy.totemSavedThem(player.isAlive())) {
				// The totem did its job; the logout penalty is spent.
				ClaimMap.LOGGER.info("[Combat] {} ใช้ totemกันตายจากการออกเกม ({})", player.getScoreboardName(), reason);
				return;
			}
			if (!player.isAlive() || player.isRemoved()) return;
		}

		player.setHealth(0.0f);
		player.die(player.damageSources().genericKill());
		// Belt and braces: if something already re-raised the health (a plugin's
		// respawn hook), finish the job explicitly.
		if (player.isAlive() && !player.isRemoved()) {
			player.setHealth(0.0f);
		}
	}

	/**
	 * Last-resort penalty when the server thread missed the removal window: the
	 * player entity is gone, so drop the copied inventory at the last position
	 * and wipe it, instead of letting the logger keep everything.
	 */
	private void dropAtLogout(ServerPlayer player, ServerLevel level, BlockPos pos,
			String name, String reason, List<ItemStack> loot) {
		int xp = Math.max(0, player.totalExperience);
		if (player.isDeadOrDying()) return;
		if (!player.isRemoved() && player.isAlive()) {
			// The queued kill did run after all — let the normal death drop the loot.
			performKill(player, reason, false);
			return;
		}
		player.getInventory().clearContent();
		player.experienceLevel = 0;
		player.totalExperience = 0;
		player.experienceProgress = 0.0f;
		notifyCombatLog(name, reason);
		for (ItemStack stack : loot) {
			Block.popResource(level, pos, stack);
		}
		// Vanilla drops experience as orbs on death; the fallback wiped the
		// inventory in place, so spawn the orbs too instead of silently deleting
		// the logger's XP.
		if (xp > 0) {
			net.minecraft.world.entity.ExperienceOrb.award(level,
					net.minecraft.world.phys.Vec3.atCenterOf(pos), xp);
		}
	}

	/**
	 * Reports a combat-log penalty to the server log only. It is deliberately
	 * not broadcast in game: ordinary players should not get a chat line every
	 * time someone disconnects mid-fight; the death itself still produces the
	 * normal death message.
	 */
	private static void notifyCombatLog(String name, String reason) {
		// Server log only (not in-game chat) so admins can still see it.
		ClaimMap.LOGGER.info("[Combat] {} หนีการต่อสู้ ({}) และถูกสังหาร", name, reason);
	}

	/** The green/grey "|||||" bar for {@code seconds}, up to ten cells. */
	private static String bar(long seconds) {
		int filled = (int) Math.min(10, Math.max(0, (seconds + 2) / 3));
		StringBuilder sb = new StringBuilder("§a");
		for (int i = 0; i < 10; i++) {
			if (i == filled) sb.append("§7");
			sb.append('|');
		}
		return sb.toString();
	}
}
