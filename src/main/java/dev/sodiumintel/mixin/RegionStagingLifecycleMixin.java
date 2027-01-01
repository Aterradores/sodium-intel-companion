package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.sodiumintel.RendererReloadStaging;
import net.caffeinemc.mods.sodium.client.gpu.arena.staging.StagingBuffer;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = RenderRegionManager.class, remap = false)
abstract class RegionStagingLifecycleMixin {
    @WrapOperation(method = "delete", at = @At(value = "INVOKE", target =
            "Lnet/caffeinemc/mods/sodium/client/gpu/arena/staging/StagingBuffer;delete()V"))
    private void sodiumIntel$retireStaging(StagingBuffer staging, Operation<Void> original) {
        if (!RendererReloadStaging.retain(staging)) original.call(staging);
    }

    @Inject(method = "createStagingBuffer", at = @At("HEAD"), cancellable = true)
    private static void sodiumIntel$reuseStaging(CallbackInfoReturnable<StagingBuffer> callback) {
        var retained = RendererReloadStaging.claim();
        if (retained != null) callback.setReturnValue(retained);
    }
}
