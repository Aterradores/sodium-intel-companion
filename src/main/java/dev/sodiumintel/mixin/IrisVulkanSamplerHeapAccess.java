package dev.sodiumintel.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.vulkan.VulkanSamplerHeap", remap = false)
public interface IrisVulkanSamplerHeapAccess {
    @Accessor("graphicsLayout")
    long sodiumIntel$graphicsLayout();

    @Accessor("computeLayout")
    long sodiumIntel$computeLayout();
}
