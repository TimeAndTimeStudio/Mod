package studio.timeandtime.claimmap.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.NaturalSpawner;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import studio.timeandtime.claimmap.world.WorldManager;

import java.util.List;

/**
 * Blocks natural mob spawning inside the lobby dimension only.
 *
 * <p>Minecraft 26.3 gamerules are server-wide: {@code ServerLevel#getGameRules()}
 * simply returns {@code MinecraftServer#getGameRules()}. The old lobby setup ran
 * {@code gamerule spawn_mobs false} with the lobby as the command source, which
 * therefore disabled natural spawning in <em>every</em> world (the main world
 * stopped spawning animals by day and monsters at night).
 *
 * <p>Cancelling {@link NaturalSpawner#spawnForChunk} for the lobby level keeps
 * the lobby mob-free without touching the main world's gamerules.
 */
@Mixin(NaturalSpawner.class)
public abstract class LobbySpawnMixin {

	@Inject(method = "spawnForChunk", at = @At("HEAD"), cancellable = true)
	private static void timesmp$skipLobbyNaturalSpawning(ServerLevel level, LevelChunk chunk,
			NaturalSpawner.SpawnState spawnState, List<MobCategory> categories, CallbackInfo ci) {
		if (WorldManager.isLobby(level)) {
			ci.cancel();
		}
	}
}
