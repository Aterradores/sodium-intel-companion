package dev.sodiumintel.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanRenderPipeline;
import dev.sodiumintel.VulkanPipelineCacheBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = VulkanRenderPipeline.class, priority = 1100, remap = false)
abstract class VulkanRenderPipelineMixin {
    @Unique
    private static final String VK_CREATE_GRAPHICS_PIPELINES =
            "Lorg/lwjgl/vulkan/VK12;vkCreateGraphicsPipelines(Lorg/lwjgl/vulkan/VkDevice;JLorg/lwjgl/vulkan/VkGraphicsPipelineCreateInfo$Buffer;Lorg/lwjgl/vulkan/VkAllocationCallbacks;Ljava/nio/LongBuffer;)I";

    @Unique
    private static final ThreadLocal<long[]> sodiumIntel$compileStart = ThreadLocal.withInitial(() -> new long[1]);

    @ModifyArg(method = "compile",
            at = @At(value = "INVOKE", target = VK_CREATE_GRAPHICS_PIPELINES),
            index = 1)
    private static long sodiumIntel$usePipelineCache(long cache) {
        return VulkanPipelineCacheBridge.activeCacheForRenderPearl(cache);
    }

    @Inject(method = "compile",
            at = @At(value = "INVOKE", target = VK_CREATE_GRAPHICS_PIPELINES, shift = At.Shift.BEFORE))
    private static void sodiumIntel$beforeCreateGraphicsPipeline(CallbackInfoReturnable<?> cir) {
        if (VulkanPipelineCacheBridge.diagnosticsEnabled()) {
            sodiumIntel$compileStart.get()[0] = System.nanoTime();
        }
    }

    @Inject(method = "compile",
            at = @At(value = "INVOKE", target = VK_CREATE_GRAPHICS_PIPELINES, shift = At.Shift.AFTER))
    private static void sodiumIntel$afterCreateGraphicsPipeline(CallbackInfoReturnable<?> cir) {
        if (VulkanPipelineCacheBridge.diagnosticsEnabled()) {
            VulkanPipelineCacheBridge.recordRenderPearlCompile(System.nanoTime() - sodiumIntel$compileStart.get()[0]);
        }
    }
}
