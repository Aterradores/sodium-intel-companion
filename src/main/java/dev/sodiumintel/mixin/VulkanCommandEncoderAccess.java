package dev.sodiumintel.mixin;

import com.mojang.renderpearl.backend.vulkan.Destroyable;
import com.mojang.renderpearl.backend.vulkan.DestructionQueue;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(value = VulkanCommandEncoder.class, remap = false)
public interface VulkanCommandEncoderAccess {
    @Accessor("destroyQueue")
    DestructionQueue<Destroyable> sodiumIntel$destroyQueue();

    @Invoker("commandBuffer")
    VkCommandBuffer sodiumIntel$commandBuffer();
}
