package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.sodiumintel.GpuCapture;
import org.lwjgl.vulkan.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets = "com.mojang.renderpearl.backend.vulkan.VulkanQueue$Submission", remap = false)
abstract class GpuSubmissionMixin {
    @WrapOperation(method = "close()V", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/vulkan/KHRSynchronization2;vkQueueSubmit2KHR(Lorg/lwjgl/vulkan/VkQueue;Lorg/lwjgl/vulkan/VkSubmitInfo2$Buffer;J)I"))
    private int sic$capture(VkQueue q, VkSubmitInfo2.Buffer info, long fence, Operation<Integer> original) {
        long start = System.nanoTime();
        GpuCapture.enteringSubmit(q);
        boolean completedCall = false;
        try {
            int rc = original.call(q, info, fence);
            completedCall = true;
            GpuCapture.submitted(q, rc, start);
            return rc;
        } finally {
            if (!completedCall) GpuCapture.submitAborted(q);
        }
    }
}
