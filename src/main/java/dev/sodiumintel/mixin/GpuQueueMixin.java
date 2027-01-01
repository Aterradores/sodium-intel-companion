package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.sodiumintel.GpuCapture;
import org.lwjgl.vulkan.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(targets="com.mojang.renderpearl.backend.vulkan.VulkanQueue",remap=false)
abstract class GpuQueueMixin {
    @WrapOperation(method="waitIdle()V",at=@At(value="INVOKE",
            target="Lorg/lwjgl/vulkan/VK12;vkQueueWaitIdle(Lorg/lwjgl/vulkan/VkQueue;)I"))
    private int sic$capture(VkQueue q, Operation<Integer> original) {
        int rc=original.call(q);
        GpuCapture.idle(q,rc);
        return rc;
    }
}
