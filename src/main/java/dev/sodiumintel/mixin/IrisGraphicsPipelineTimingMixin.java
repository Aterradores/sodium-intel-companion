package dev.sodiumintel.mixin;

import dev.sodiumintel.VulkanPipelineCacheBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Diagnostic-only timing around Iris graphics pipeline driver compilation. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.vulkan.VulkanGraphicsPipeline", remap = false)
abstract class IrisGraphicsPipelineTimingMixin {
    @Unique
    private static final String VK_CREATE_GRAPHICS_PIPELINES =
            "Lorg/lwjgl/vulkan/VK10;vkCreateGraphicsPipelines(Lorg/lwjgl/vulkan/VkDevice;JLorg/lwjgl/vulkan/VkGraphicsPipelineCreateInfo$Buffer;Lorg/lwjgl/vulkan/VkAllocationCallbacks;Ljava/nio/LongBuffer;)I";

    @Unique
    private static final ThreadLocal<long[]> sodiumIntel$start = ThreadLocal.withInitial(() -> new long[1]);

    @Inject(method = "<init>(Lorg/lwjgl/vulkan/VkDevice;Lnet/irisshaders/iris/vulkan/VulkanSamplerHeap;Ljava/util/Map;[IILjava/util/List;Ljava/util/List;Ljava/util/BitSet;Lnet/irisshaders/iris/vulkan/VulkanGraphicsPipeline$WorldState;ILnet/irisshaders/iris/vulkan/VulkanGraphicsPipeline$ShaderLibrary;JZ)V",
            at = @At(value = "INVOKE", target = VK_CREATE_GRAPHICS_PIPELINES, shift = At.Shift.BEFORE),
            require = 0)
    private void sodiumIntel$beforeIrisGraphicsCompile(CallbackInfo ci) {
        sodiumIntel$start.get()[0] = System.nanoTime();
    }

    @Inject(method = "<init>(Lorg/lwjgl/vulkan/VkDevice;Lnet/irisshaders/iris/vulkan/VulkanSamplerHeap;Ljava/util/Map;[IILjava/util/List;Ljava/util/List;Ljava/util/BitSet;Lnet/irisshaders/iris/vulkan/VulkanGraphicsPipeline$WorldState;ILnet/irisshaders/iris/vulkan/VulkanGraphicsPipeline$ShaderLibrary;JZ)V",
            at = @At(value = "INVOKE", target = VK_CREATE_GRAPHICS_PIPELINES, shift = At.Shift.AFTER),
            require = 0)
    private void sodiumIntel$afterIrisGraphicsCompile(CallbackInfo ci) {
        VulkanPipelineCacheBridge.recordIrisGraphicsCompile(System.nanoTime() - sodiumIntel$start.get()[0]);
    }
}
