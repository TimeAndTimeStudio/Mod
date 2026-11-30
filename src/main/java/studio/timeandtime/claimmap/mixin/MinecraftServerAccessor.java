package studio.timeandtime.claimmap.mixin;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.SavedDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Exposes the server's saved-data storage so extra worlds can create the same
 * {@code WanderingTraderSpawner} vanilla gives the overworld.
 */
@Mixin(MinecraftServer.class)
public interface MinecraftServerAccessor {

	@Accessor("savedDataStorage")
	SavedDataStorage claimmap$savedDataStorage();
}
