package dev.sodiumintel.mixin;

import net.irisshaders.iris.samplers.PackSamplers;
import net.irisshaders.iris.samplers.SamplerBindingPlan;
import net.irisshaders.iris.samplers.SamplerHeapLayout;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.vulkan.VulkanPackResources", remap = false)
public interface IrisVulkanPackResourcesAccess {
    @Accessor("pack")
    PackSamplers sodiumIntel$pack();

    @Accessor("descriptors")
    Map<SamplerHeapLayout.Slot, SamplerBindingPlan.DescriptorIndices> sodiumIntel$descriptors();
}
