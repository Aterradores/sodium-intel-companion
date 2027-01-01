package dev.sodiumintel.mixin;

import dev.sodiumintel.VulkanPipelineCacheBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Diagnostic-only timing around Iris color mipmap compute pipeline compilation. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.vulkan.VulkanColorMipmaps", remap = false)
abstract class IrisMipmapPipelineTimingMixin {
    @Unique
    private static final String VK_CREATE_COMPUTE_PIPELINES =
            "Lorg/lwjgl/vulkan/VK10;vkCreateComputePipelines(Lorg/lwjgl/vulkan/VkDevice;JLorg/lwjgl/vulkan/VkComputePipelineCreateInfo$Buffer;Lorg/lwjgl/vulkan/VkAllocationCallbacks;Ljava/nio/LongBuffer;)I";

    @Unique
    private static final ThreadLocal<long[]> sodiumIntel$start = ThreadLocal.withInitial(() -> new long[1]);

    @Inject(method = "compile(Lnet/irisshaders/iris/vulkan/VulkanShaderCompiler;Ljava/lang/String;Ljava/lang/String;)J",
            at = @At(value = "INVOKE", target = VK_CREATE_COMPUTE_PIPELINES, shift = At.Shift.BEFORE),
            require = 0)
    private void sodiumIntel$beforeIrisMipmapCompile(CallbackInfoReturnable<Long> cir) {
        sodiumIntel$start.get()[0] = System.nanoTime();
    }

    @Inject(method = "compile(Lnet/irisshaders/iris/vulkan/VulkanShaderCompiler;Ljava/lang/String;Ljava/lang/String;)J",
            at = @At(value = "INVOKE", target = VK_CREATE_COMPUTE_PIPELINES, shift = At.Shift.AFTER),
            require = 0)
    private void sodiumIntel$afterIrisMipmapCompile(CallbackInfoReturnable<Long> cir) {
        VulkanPipelineCacheBridge.recordIrisMipmapCompile(System.nanoTime() - sodiumIntel$start.get()[0]);
    }
}
