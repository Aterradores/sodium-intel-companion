package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.sodiumintel.ChunkIndexMath;
import dev.sodiumintel.CpuAudit;
import dev.sodiumintel.IntelHardware;
import static dev.sodiumintel.DriverPlan.Feature.CHUNK_INDEX;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Only replace the two constant-diameter remainders. Keep range checks,
 * atomic chunk lookup and validity checks exactly where Minecraft put them. */
@Mixin(targets = "net.minecraft.client.multiplayer.ClientChunkCache$Storage")
abstract class ClientChunkIndexMixin {
    @Shadow @Final private int viewRange;
    @Unique private long sodiumIntel$reciprocal;

    @Inject(method = "<init>", at = @At("RETURN"), require = 0)
    private void sodiumIntel$prepareIndex(CallbackInfo ci) {
        if (IntelHardware.cachedIntelVulkan(CHUNK_INDEX)) sodiumIntel$reciprocal = ChunkIndexMath.multiplier(viewRange);
    }

    @WrapOperation(method = "getIndex(II)I", at = @At(value = "INVOKE",
            target = "Ljava/lang/Math;floorMod(II)I"), require = 0)
    private int sodiumIntel$wrap(int value, int range, Operation<Integer> original) {
        long factor = sodiumIntel$reciprocal;
        if (factor == 0 || range != viewRange) return original.call(value, range);
        int wrapped = ChunkIndexMath.wrap(value, range, factor);
        if (CpuAudit.ENABLED) return CpuAudit.checkIndex(wrapped, original.call(value, range));
        return wrapped;
    }
}
