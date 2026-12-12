package dev.sodiumintel.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import dev.sodiumintel.VulkanPipelineCacheBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Runs after Iris's MixinVulkanDevice (default priority 1000) on {@code <init>} TAIL
 * so any disk-backed Intel {@code VkPipelineCache} can be merged into Iris's cache,
 * and saves atomically during {@code close()} before {@code vmaDestroyAllocator}
 * and before Iris destroys its cache at {@code vkDestroyDevice}.
 */
@Mixin(value = VulkanDevice.class, priority = 1100, remap = false)
abstract class VulkanDevicePipelineCacheMixin {
    @Inject(method = "<init>", at = @At("TAIL"))
    private void sodiumIntel$initPipelineCache(CallbackInfo ci) {
        VulkanPipelineCacheBridge.onDeviceCreated((VulkanDevice) (Object) this);
    }

    @Inject(method = "close", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/util/vma/Vma;vmaDestroyAllocator(J)V"))
    private void sodiumIntel$saveAndClosePipelineCache(CallbackInfo ci) {
        VulkanPipelineCacheBridge.onDeviceClosing((VulkanDevice) (Object) this);
    }
}
