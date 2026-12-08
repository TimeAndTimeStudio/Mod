package studio.timeandtime.claimmap.mixin;

import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import studio.timeandtime.claimmap.ClaimMap;
import studio.timeandtime.claimmap.antixray.AntiXrayEngine;

/**
 * Intercepts chunk packet serialization to obfuscate buried ores (and fake ores
 * in Mode 2) without mutating the live {@link LevelChunk}.
 */
@Mixin(ClientboundLevelChunkPacketData.class)
public abstract class AntiXrayChunkPacketMixin {
	@Unique
	private static final ThreadLocal<LevelChunkSection[]> TIMESMP_OBFUSCATED = new ThreadLocal<>();

	@Unique
	private static volatile boolean timesmp$loggedFirstObf;

	@Inject(method = "<init>(Lnet/minecraft/world/level/chunk/LevelChunk;)V", at = @At("HEAD"))
	private static void timesmp$prepareObfuscated(LevelChunk chunk, CallbackInfo ci) {
		AntiXrayEngine engine = ClaimMap.antiXray();
		if (engine == null || !engine.isActiveFor(chunk)) {
			TIMESMP_OBFUSCATED.remove();
			return;
		}
		LevelChunkSection[] orig = chunk.getSections();
		LevelChunkSection[] copy = new LevelChunkSection[orig.length];
		boolean anyChanged = false;
		for (int i = 0; i < orig.length; i++) {
			try {
				LevelChunkSection obf = engine.obfuscateSection(chunk, orig[i], i);
				copy[i] = obf;
				if (obf != orig[i]) anyChanged = true;
			} catch (RuntimeException e) {
				ClaimMap.LOGGER.warn("[antixray] obfuscateSection failed: {}", e.getMessage());
				copy[i] = orig[i];
			}
		}
		if (anyChanged) {
			TIMESMP_OBFUSCATED.set(copy);
			if (!timesmp$loggedFirstObf) {
				timesmp$loggedFirstObf = true;
				ClaimMap.LOGGER.info("[antixray] Active and obfuscating chunks (dim={})",
						chunk.getLevel().dimension());
			}
		} else {
			TIMESMP_OBFUSCATED.remove();
		}
	}

	@Redirect(
			method = "calculateChunkSize",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunk;getSections()[Lnet/minecraft/world/level/chunk/LevelChunkSection;")
	)
	private static LevelChunkSection[] timesmp$redirectSizeSections(LevelChunk chunk) {
		LevelChunkSection[] obf = TIMESMP_OBFUSCATED.get();
		return obf != null ? obf : chunk.getSections();
	}

	@Redirect(
			method = "extractChunkData",
			at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunk;getSections()[Lnet/minecraft/world/level/chunk/LevelChunkSection;")
	)
	private static LevelChunkSection[] timesmp$redirectExtractSections(LevelChunk chunk) {
		LevelChunkSection[] obf = TIMESMP_OBFUSCATED.get();
		return obf != null ? obf : chunk.getSections();
	}

	@Inject(method = "<init>(Lnet/minecraft/world/level/chunk/LevelChunk;)V", at = @At("RETURN"))
	private void timesmp$cleanupObfuscated(LevelChunk chunk, CallbackInfo ci) {
		TIMESMP_OBFUSCATED.remove();
	}
}
