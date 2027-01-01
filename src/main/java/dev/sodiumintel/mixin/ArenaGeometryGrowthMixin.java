package dev.sodiumintel.mixin;

import dev.sodiumintel.ArenaGrowthPolicy;
import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.IntelHardware;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "net.caffeinemc.mods.sodium.client.gpu.arena.ArenaAggregator$2", remap = false)
abstract class ArenaGeometryGrowthMixin {
    @Inject(method = "calculateArenaSize(IJ)J", at = @At("RETURN"), cancellable = true)
    private void sodiumIntel$bound(int count, long minimum, CallbackInfoReturnable<Long> callback) {
        var gpu = IntelHardware.current();
        if (gpu.deviceId() != 0x5917 || !gpu.isIntegratedWindowsUma() || !IntelCompanion.vulkanTransfers()) return;
        long offered = callback.getReturnValueJ();
        long bounded = Boolean.getBoolean("sodiumintel.experimental.boundGeometry")
                ? ArenaGrowthPolicy.choose(offered, minimum) : offered;
        if (dev.sodiumintel.GpuCapture.memory()) {
            dev.sodiumintel.GpuCapture.observe("geometryOffer",0,System.nanoTime(),minimum,offered);
            dev.sodiumintel.GpuCapture.observe("geometryChoice",0,System.nanoTime(),count,bounded);
        }
        if (bounded != offered) callback.setReturnValue(bounded);
    }
}
