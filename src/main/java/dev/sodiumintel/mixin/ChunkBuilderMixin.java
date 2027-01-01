package dev.sodiumintel.mixin;

import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.IntelHardware;
import dev.sodiumintel.TerrainPolicy;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.executor.ChunkBuilder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ChunkBuilder.class, remap = false)
abstract class ChunkBuilderMixin {
    @Inject(method = "getOptimalThreadCount", at = @At("RETURN"), cancellable = true)
    private static void sodiumIntel$reserveCpuTime(CallbackInfoReturnable<Integer> callback) {
        if (!IntelCompanion.workerHeadroom()) return;
        var device = IntelHardware.current();
        if (!device.intelVulkan()) return;

        int original = callback.getReturnValueI();
        int count = TerrainPolicy.automaticWorkerCount(original, Runtime.getRuntime().availableProcessors(),
                device.isIntegratedUma());
        if (count != original) {
            IntelCompanion.LOGGER.info("Automatic chunk workers: {} (Sodium default: {})", count, original);
            callback.setReturnValue(count);
        }
    }
}
