package dev.sodiumintel.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import dev.sodiumintel.VulkanPipelineCacheBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Optional process totals. No access to device state or pipeline caches on close. */
@Mixin(value = VulkanDevice.class, remap = false)
abstract class VulkanDevicePipelineCacheMixin {
    @Inject(method = "close()V", at = @At("RETURN"))
    private void sodiumIntel$logCompileTimes(CallbackInfo ci) {
        VulkanPipelineCacheBridge.logDiagnostics();
    }
}
