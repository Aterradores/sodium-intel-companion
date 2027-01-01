package dev.sodiumintel.mixin;

import dev.sodiumintel.VulkanPipelineCacheBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Diagnostic-only timing around Iris compute pipeline driver compilation. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.vulkan.VulkanComputePipeline", remap = false)
abstract class IrisComputePipelineTimingMixin {
    @Unique
    private static final String VK_CREATE_COMPUTE_PIPELINES =
            "Lorg/lwjgl/vulkan/VK10;vkCreateComputePipelines(Lorg/lwjgl/vulkan/VkDevice;JLorg/lwjgl/vulkan/VkComputePipelineCreateInfo$Buffer;Lorg/lwjgl/vulkan/VkAllocationCallbacks;Ljava/nio/LongBuffer;)I";

    @Unique
    private static final ThreadLocal<long[]> sodiumIntel$start = ThreadLocal.withInitial(() -> new long[1]);

    @Inject(method = "compile(Lnet/irisshaders/iris/vulkan/VulkanSamplerHeap;)V",
            at = @At(value = "INVOKE", target = VK_CREATE_COMPUTE_PIPELINES, shift = At.Shift.BEFORE),
            require = 0)
    private void sodiumIntel$beforeIrisComputeCompile(CallbackInfo ci) {
        sodiumIntel$start.get()[0] = System.nanoTime();
    }

    @Inject(method = "compile(Lnet/irisshaders/iris/vulkan/VulkanSamplerHeap;)V",
            at = @At(value = "INVOKE", target = VK_CREATE_COMPUTE_PIPELINES, shift = At.Shift.AFTER),
            require = 0)
    private void sodiumIntel$afterIrisComputeCompile(CallbackInfo ci) {
        VulkanPipelineCacheBridge.recordIrisComputeCompile(System.nanoTime() - sodiumIntel$start.get()[0]);
    }
}
