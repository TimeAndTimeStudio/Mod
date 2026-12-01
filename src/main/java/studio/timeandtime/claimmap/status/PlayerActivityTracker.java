package studio.timeandtime.claimmap.status;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import studio.timeandtime.claimmap.ClaimMapConfig;
import studio.timeandtime.claimmap.ItemCodecs;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Turns gameplay events into a short English description of what each player is
 * doing, plus the last few actions and an AFK timer. Everything is in memory.
 */
public final class PlayerActivityTracker {
	private static final int RECENT_LIMIT = 5;
	private static final long DEDUPE_MS = 250;

	private final int afkSeconds;
	private final Map<UUID, State> states = new ConcurrentHashMap<>();

	public PlayerActivityTracker(ClaimMapConfig config) {
		this.afkSeconds = Math.max(10, config.statusActivityAfkSeconds);
	}

	public void register() {
		PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, blockEntity) -> {
			if (player instanceof ServerPlayer sp) {
				touch(sp, "break", blockId(state.getBlock()));
			}
		});

		UseBlockCallback.EVENT.register((player, world, hand, hitResult) -> {
			if (player instanceof ServerPlayer sp) {
				BlockPos pos = hitResult.getBlockPos();
				touch(sp, "use_block", blockId(world.getBlockState(pos).getBlock()));
			}
			return InteractionResult.PASS;
		});

		UseItemCallback.EVENT.register((player, world, hand) -> {
			if (player instanceof ServerPlayer sp) {
				ItemStack stack = player.getItemInHand(hand);
				if (!stack.isEmpty()) {
					String id = ItemCodecs.idOf(stack);
					touch(sp, "use_item", id);
					if ("minecraft:fishing_rod".equals(id)) {
						state(sp).fishingAt = System.currentTimeMillis();
					}
				}
			}
			return InteractionResult.PASS;
		});

		AttackEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
			if (player instanceof ServerPlayer sp) {
				combat(sp, entityId(entity));
			}
			return InteractionResult.PASS;
		});

		ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, damage, blocked) -> {
			if (entity instanceof ServerPlayer sp && source != null) {
				Entity attacker = source.getEntity();
				combat(sp, attacker == null ? "damage" : entityId(attacker));
			}
		});

		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (entity instanceof ServerPlayer sp) {
				State st = state(sp);
				long now = System.currentTimeMillis();
				st.diedAt = now;
				st.lastActionAt = now;
				st.lastActiveAt = now;
				st.lastActionType = "death";
				st.lastActionDetail = "died";
				push(st, "death", "died", now);
			}
		});

		ServerMessageEvents.CHAT_MESSAGE.register((message, sender, params) -> {
			if (sender == null) return;
			State st = state(sender);
			long now = System.currentTimeMillis();
			st.chatAt = now;
			touch(sender, "chat", "chat");
		});

		ServerMessageEvents.COMMAND_MESSAGE.register((message, source, params) -> {
			ServerPlayer player = source.getPlayer();
			if (player == null) return;
			State st = state(player);
			long now = System.currentTimeMillis();
			st.commandAt = now;
			st.commandName = commandName(message.signedContent());
			touch(player, "command", "/" + st.commandName);
		});

		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			ServerPlayer player = handler.getPlayer();
			if (player != null) ensure(player);
		});

		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
			ServerPlayer player = handler.getPlayer();
			if (player != null) states.remove(player.getUUID());
		});
	}

	/** Prepares state for a player that is already online (or joining). */
	public void ensure(ServerPlayer player) {
		State st = state(player);
		if (st.joinAt == 0) {
			long now = System.currentTimeMillis();
			st.joinAt = now;
			st.lastActionAt = now;
			st.lastActiveAt = now;
			st.lastX = player.getX();
			st.lastZ = player.getZ();
		}
	}

	/** Current activity label; also refreshes the movement/AFK heuristic. */
	public String describe(ServerPlayer player) {
		State st = state(player);
		long now = System.currentTimeMillis();
		double dx = player.getX() - st.lastX;
		double dz = player.getZ() - st.lastZ;
		double dist = Math.sqrt(dx * dx + dz * dz);
		long dt = now - st.lastMoveAt;
		st.lastX = player.getX();
		st.lastZ = player.getZ();
		st.lastMoveAt = now;
		if (dt > 0 && dt < 5_000) {
			st.speed = dist * 1000.0 / dt;
		} else {
			st.speed = 0;
		}
		if (st.speed > 0.5) st.lastActiveAt = now;

		if (now - st.diedAt < 10_000) return "Dead";
		if (player.isSleeping()) return "Sleeping";
		Entity vehicle = player.getVehicle();
		if (vehicle != null) return "Riding " + entityId(vehicle);
		if (now - st.fishingAt < 10_000) return "Fishing";
		if (now - st.attackAt < 5_000) return "Fighting " + st.attackDetail;
		if (now - st.breakAt < 5_000) return "Mining " + st.breakDetail;
		if (now - st.useBlockAt < 5_000) return "Using " + st.useBlockDetail;
		if (now - st.useItemAt < 5_000) return "Using " + st.useItemDetail;
		if (now - st.chatAt < 10_000) return "Chatting";
		if (now - st.commandAt < 10_000) {
			return st.commandName.isEmpty() ? "Command" : "Command /" + st.commandName;
		}
		if (st.speed > 0.5) {
			if (player.isSwimming()) return "Swimming";
			if (player.getAbilities().flying) return "Flying";
			return player.isSprinting() ? "Running" : "Walking";
		}
		if (st.lastActiveAt > 0 && now - st.lastActiveAt > afkSeconds * 1000L) return "AFK";
		return "Idle";
	}

	public long onlineSeconds(ServerPlayer player) {
		State st = state(player);
		if (st.joinAt == 0) return 0;
		return Math.max(0, (System.currentTimeMillis() - st.joinAt) / 1000L);
	}

	public long afkSeconds(ServerPlayer player) {
		State st = state(player);
		if (st.lastActiveAt == 0) return 0;
		return Math.max(0, (System.currentTimeMillis() - st.lastActiveAt) / 1000L);
	}

	public StatusSnapshot.ActionInfo lastAction(ServerPlayer player) {
		State st = state(player);
		if (st.lastActionAt == 0) return null;
		long ago = Math.max(0, (System.currentTimeMillis() - st.lastActionAt) / 1000L);
		return new StatusSnapshot.ActionInfo(st.lastActionType, st.lastActionDetail, ago);
	}

	public List<StatusSnapshot.ActionInfo> recent(ServerPlayer player) {
		State st = state(player);
		long now = System.currentTimeMillis();
		List<StatusSnapshot.ActionInfo> out = new ArrayList<>();
		for (Action a : st.recent) {
			out.add(new StatusSnapshot.ActionInfo(a.type(), a.detail(), Math.max(0, (now - a.at()) / 1000L)));
		}
		return out;
	}

	private State state(ServerPlayer player) {
		return states.computeIfAbsent(player.getUUID(), uuid -> new State());
	}

	private void combat(ServerPlayer player, String detail) {
		State st = state(player);
		long now = System.currentTimeMillis();
		st.attackAt = now;
		st.attackDetail = detail;
		touch(player, "attack", detail);
	}

	private void touch(ServerPlayer player, String type, String detail) {
		State st = state(player);
		long now = System.currentTimeMillis();
		if (now - st.lastTouchAt < DEDUPE_MS && type.equals(st.lastTouchType) && detail.equals(st.lastTouchDetail)) {
			return;
		}
		st.lastTouchAt = now;
		st.lastTouchType = type;
		st.lastTouchDetail = detail;
		st.lastActionAt = now;
		st.lastActiveAt = now;
		st.lastActionType = type;
		st.lastActionDetail = detail;
		switch (type) {
			case "break" -> {
				st.breakAt = now;
				st.breakDetail = detail;
			}
			case "use_block" -> {
				st.useBlockAt = now;
				st.useBlockDetail = detail;
			}
			case "use_item" -> {
				st.useItemAt = now;
				st.useItemDetail = detail;
			}
			default -> {
			}
		}
		push(st, type, detail, now);
	}

	private static void push(State st, String type, String detail, long now) {
		st.recent.addFirst(new Action(type, detail, now));
		while (st.recent.size() > RECENT_LIMIT) st.recent.removeLast();
	}

	private static String blockId(Block block) {
		Identifier id = BuiltInRegistries.BLOCK.getKey(block);
		return id == null ? "unknown" : id.toString();
	}

	private static String entityId(Entity entity) {
		Identifier id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
		return id == null ? "unknown" : id.toString();
	}

	private static String commandName(String raw) {
		if (raw == null) return "";
		String s = raw.startsWith("/") ? raw.substring(1) : raw;
		int space = s.indexOf(' ');
		if (space > 0) s = s.substring(0, space);
		return s.length() > 32 ? s.substring(0, 32) : s;
	}

	private record Action(String type, String detail, long at) {
	}

	private static final class State {
		long joinAt;
		long lastActionAt;
		long lastActiveAt;
		String lastActionType = "join";
		String lastActionDetail = "";
		long lastTouchAt;
		String lastTouchType = "";
		String lastTouchDetail = "";
		long diedAt;
		long fishingAt;
		long attackAt;
		long breakAt;
		long useBlockAt;
		long useItemAt;
		long chatAt;
		long commandAt;
		long lastMoveAt;
		double lastX;
		double lastZ;
		double speed;
		String attackDetail = "";
		String breakDetail = "";
		String useBlockDetail = "";
		String useItemDetail = "";
		String commandName = "";
		final Deque<Action> recent = new ArrayDeque<>();
	}
}