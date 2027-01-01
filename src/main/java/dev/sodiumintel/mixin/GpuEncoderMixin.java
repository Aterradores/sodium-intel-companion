package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.backend.vulkan.*;
import dev.sodiumintel.GpuCapture;
import org.lwjgl.vulkan.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(value = VulkanCommandEncoder.class, remap = false)
abstract class GpuEncoderMixin {
    @Shadow @Final private VulkanDevice device;
    @Shadow @Final private long submitSemaphore;
    @Shadow private long currentSubmitIndex;
    @Shadow private long completedSubmitIndex;
    @Shadow private VkCommandBuffer currentInitCommandBuffer;
    @Shadow private VkCommandBuffer currentCommandBuffer;
    @Unique private long sic$wait, sic$known, sic$send;

    @Inject(method = "commandBuffer", at = @At(value = "RETURN", ordinal = 1))
    private void sic$begin(CallbackInfoReturnable<VkCommandBuffer> ci) {
        GpuCapture.begin(device, ci.getReturnValue(), currentSubmitIndex, submitSemaphore);
    }

    @Inject(method = "objectInitCommandBuffer", at = @At(value = "RETURN", ordinal = 1))
    private void sic$beginInit(CallbackInfoReturnable<VkCommandBuffer> ci) {
        GpuCapture.beginInit(device, ci.getReturnValue(), currentSubmitIndex);
    }

    @Inject(method = "endCommandBuffer", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/vulkan/VK12;vkEndCommandBuffer(Lorg/lwjgl/vulkan/VkCommandBuffer;)I", ordinal = 0))
    private void sic$endInit(CallbackInfo ci) {
        GpuCapture.endInit(device, currentInitCommandBuffer);
    }

    @Inject(method = "endCommandBuffer", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/vulkan/VK12;vkEndCommandBuffer(Lorg/lwjgl/vulkan/VkCommandBuffer;)I", ordinal = 1))
    private void sic$end(CallbackInfo ci) {
        GpuCapture.end(device, currentCommandBuffer);
    }

    @Inject(method = "submit", at = @At(value = "INVOKE",
            target = "Lcom/mojang/renderpearl/backend/vulkan/VulkanQueue$Submission;close()V"))
    private void sic$before(CallbackInfo ci) {
        GpuCapture.beforeSubmit(device, currentSubmitIndex);
        sic$send = System.nanoTime();
    }

    @Inject(method = "submit", at = @At(value = "INVOKE",
            target = "Lcom/mojang/renderpearl/backend/vulkan/VulkanQueue$Submission;close()V", shift = At.Shift.AFTER))
    private void sic$sent(CallbackInfo ci) {
        GpuCapture.observe("submit", currentSubmitIndex, sic$send, completedSubmitIndex, submitSemaphore);
    }

    @Inject(method = "awaitSubmitCompletion(JJ)Z", at = @At("HEAD"))
    private void sic$waiting(long id, long timeout, CallbackInfoReturnable<Boolean> ci) {
        if (timeout != 0) { GpuCapture.waiting(device, id); sic$known = completedSubmitIndex; sic$wait = System.nanoTime(); }
    }

    @Inject(method = "awaitSubmitCompletion(JJ)Z", at = @At("RETURN"))
    private void sic$waited(long id, long timeout, CallbackInfoReturnable<Boolean> ci) {
        if (timeout != 0 && id > sic$known) {
            GpuCapture.observe(ci.getReturnValueZ() ? "wait" : "timeout", id, sic$wait, sic$known, completedSubmitIndex);
        }
    }

    @Inject(method = "submit", at = @At("RETURN"))
    private void sic$retire(CallbackInfo ci) {
        GpuCapture.retire(device, completedSubmitIndex);
    }

    @WrapOperation(method = "awaitSubmitCompletion(JJ)Z", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/vulkan/VK12;vkWaitSemaphores(Lorg/lwjgl/vulkan/VkDevice;Lorg/lwjgl/vulkan/VkSemaphoreWaitInfo;J)I"))
    private int sic$nativeWait(VkDevice vk, VkSemaphoreWaitInfo info, long timeout, Operation<Integer> original) {
        if (timeout == 0) return original.call(vk, info, timeout);
        long start = System.nanoTime();
        int result = original.call(vk, info, timeout);
        GpuCapture.waited(device, start, result);
        return result;
    }

    @WrapMethod(method = "destroy")
    private void sic$destroyLifecycle(Operation<Void> original) {
        GpuCapture.closing(device);
        try {
            original.call();
        } finally {
            GpuCapture.destroy(device);
        }
    }
}
