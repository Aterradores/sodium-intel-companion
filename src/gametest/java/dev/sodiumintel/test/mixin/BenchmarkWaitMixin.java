package dev.sodiumintel.test.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import dev.sodiumintel.test.FrameProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = VulkanCommandEncoder.class, remap = false)
abstract class BenchmarkWaitMixin {
    @Shadow private long currentSubmitIndex;
    @Shadow private long completedSubmitIndex;

    @Inject(method = "submit()V", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lcom/mojang/renderpearl/backend/vulkan/VulkanQueue$Submission;close()V"))
    private void queued(CallbackInfo ci) {
        FrameProbe.queued(this, currentSubmitIndex);
    }

    @Inject(method = "submit()V", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lcom/mojang/renderpearl/backend/vulkan/VulkanCommandEncoder;awaitSubmitCompletion(JJ)Z"))
    private void acknowledged(CallbackInfo ci) {
        FrameProbe.acknowledged(this, completedSubmitIndex);
    }

    @Inject(method = "awaitSubmitCompletion(JJ)Z", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/vulkan/VK12;vkWaitSemaphores(Lorg/lwjgl/vulkan/VkDevice;Lorg/lwjgl/vulkan/VkSemaphoreWaitInfo;J)I"))
    private void beforeWait(long index, long timeout, CallbackInfoReturnable<Boolean> cir) {
        if (timeout != 0) FrameProbe.waiting();
    }

    @Inject(method = "awaitSubmitCompletion(JJ)Z", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lorg/lwjgl/vulkan/VK12;vkWaitSemaphores(Lorg/lwjgl/vulkan/VkDevice;Lorg/lwjgl/vulkan/VkSemaphoreWaitInfo;J)I"))
    private void afterWait(long index, long timeout, CallbackInfoReturnable<Boolean> cir) {
        if (timeout != 0) FrameProbe.waited();
    }
}
