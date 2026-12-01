package studio.timeandtime.claimmap.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.network.Connection;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.storage.LevelData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import studio.timeandtime.claimmap.ClaimMap;
import studio.timeandtime.claimmap.world.WorldManager;

/**
 * Places a joining player straight into the lobby dimension.
 *
 * <p>{@code placeNewPlayer} resolves the level once (from {@code player.level()})
 * and uses it for the login packet, the initial position and
 * {@code ServerLevel#addNewPlayer}. Changing the player's level at HEAD means
 * the client is told about the lobby from the very first packet, so a new
 * player never briefly sees the overworld spawn before being teleported.
 *
 * <p>Only the level, position and respawn config are changed here; the method
 * body still does all of its normal work for the lobby level.
 */
@Mixin(PlayerList.class)
public abstract class PlayerListLobbyMixin {

	@Inject(method = "placeNewPlayer", at = @At("HEAD"))
	private void timesmp$startInLobby(Connection connection, ServerPlayer player, CommonListenerCookie cookie,
			CallbackInfo ci) {
		if (player == null) return;
		ClaimMap mod = ClaimMap.instance();
		if (mod == null) return;
		WorldManager wm = mod.worldManager();
		if (wm == null || !wm.hasLobbyWorld()) return;
		ServerLevel lobby = wm.getLobbyLevel();
		if (lobby == null) return;

		BlockPos spawn = WorldManager.findSafeLobbySpawn(lobby);
		float spawnYaw = wm.lobbySpawnYaw();
		float spawnPitch = wm.lobbySpawnPitch();
		player.setServerLevel(lobby);
		player.setPos(spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5);
		player.setYRot(spawnYaw);
		player.setXRot(spawnPitch);
		player.setRespawnPosition(new ServerPlayer.RespawnConfig(
				LevelData.RespawnData.of(lobby.dimension(), spawn, spawnYaw, spawnPitch), true), false);
	}
}
