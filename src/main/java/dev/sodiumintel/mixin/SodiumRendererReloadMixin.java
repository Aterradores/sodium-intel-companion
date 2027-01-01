package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.sodiumintel.RendererReloadStaging;
import dev.sodiumintel.WddmDestructionBridge;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SodiumWorldRenderer.class, remap = false)
abstract class SodiumRendererReloadMixin {
    @WrapMethod(method = "initRenderer")
    private void sodiumIntel$reuseIdleStaging(Operation<Void> original) {
        try (var ignored = RendererReloadStaging.begin()) {
            original.call();
        }
    }

    @Inject(method = "unloadLevel", at = @At("TAIL"))
    private void sodiumIntel$drainDeferredDestructionsOnWorldUnload(CallbackInfo ci) {
        WddmDestructionBridge.drainOnWorldUnload();
    }
}
