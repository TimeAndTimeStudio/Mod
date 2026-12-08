package studio.timeandtime.claimmap.mixin;

import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import studio.timeandtime.claimmap.ClaimMap;
import studio.timeandtime.claimmap.anticheat.AntiCheatManager;

@Mixin(ServerGamePacketListenerImpl.class)
public abstract class AntiCheatPacketMixin {
	@Shadow public ServerPlayer player;

	@Inject(method = "handleMovePlayer", at = @At("HEAD"), cancellable = true)
	private void timesmp$onMovePlayer(ServerboundMovePlayerPacket packet, CallbackInfo ci) {
		// handleMovePlayer runs first on Netty IO thread before PacketUtils.ensureRunningOnSameThread
		// reschedules it to the Server thread — only inspect once on the Server thread!
		if (player == null || !player.level().getServer().isSameThread()) return;
		AntiCheatManager ac = ClaimMap.antiCheat();
		if (ac == null) return;
		if (ac.onMovePacket(player,
				packet.getX(player.getX()), packet.getY(player.getY()), packet.getZ(player.getZ()),
				packet.getYRot(player.getYRot()), packet.getXRot(player.getXRot()),
				packet.isOnGround(), packet.hasPosition(), packet.hasRotation())) {
			ci.cancel();
		}
	}

	@Inject(method = "handleInteract", at = @At("HEAD"), cancellable = true)
	private void timesmp$onInteract(ServerboundInteractPacket packet, CallbackInfo ci) {
		if (player == null || !player.level().getServer().isSameThread()) return;
		AntiCheatManager ac = ClaimMap.antiCheat();
		if (ac == null) return;
		Entity target = player.level().getEntityOrPart(packet.entityId());
		if (target != null && ac.onAttackEntity(player, target)) {
			ci.cancel();
		}
	}
}
