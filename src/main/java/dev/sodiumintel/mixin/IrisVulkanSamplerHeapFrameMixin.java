package dev.sodiumintel.mixin;

import dev.sodiumintel.VulkanBindingPlanPolicy;
import dev.sodiumintel.VulkanHeapFrameAccess;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.irisshaders.iris.vulkan.VulkanSamplerHeap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Maintains a flat primitive mirror of flushed image/sampler descriptors per {@code VulkanSamplerHeap$Frame}.
 * When a draw re-submits an image view or sampler that is already flushed in this frame's descriptor set
 * and has no conflicting entry in {@code pending}, skips {@code ImageSampler}/{@code DescriptorWrite}
 * heap allocations and map lookups with 100% mathematical equivalence to upstream {@code write()}.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.vulkan.VulkanSamplerHeap$Frame", remap = false)
abstract class IrisVulkanSamplerHeapFrameMixin implements VulkanHeapFrameAccess {
    @Shadow @Final private long set;
    @Shadow @Final private Long2ObjectMap<VulkanSamplerHeap.DescriptorWrite> pending;

    @Unique private final VulkanBindingPlanPolicy.DescriptorShadowTable sodiumIntel$shadow =
            new VulkanBindingPlanPolicy.DescriptorShadowTable();

    @Invoker("writeImage")
    abstract void sodiumIntel$invokeWriteImage(int index, VulkanSamplerHeap.ImageSampler image);

    @Invoker("writeSampler")
    abstract void sodiumIntel$invokeWriteSampler(int index, long sampler);

    @Inject(
            method = "flushDescriptors",
            at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/Long2ObjectMap;clear()V"),
            require = 0)
    private void sodiumIntel$recordFlushedDescriptors(CallbackInfo ci) {
        for (VulkanSamplerHeap.DescriptorWrite dw : this.pending.values()) {
            this.sodiumIntel$shadow.recordFlushed(
                    dw.binding(), dw.index(), dw.type(), dw.view(), dw.sampler(), dw.layout(), dw.buffer() != null);
        }
    }

    @Override
    public void sodiumIntel$updateImageAndSampler(int imageIdx, long view, int samplerIdx, long sampler) {
        boolean pendingEmpty = this.pending.isEmpty();
        if (!this.sodiumIntel$shadow.matchesFlushedImage(imageIdx, view)
                || (!pendingEmpty && this.pending.containsKey((1L << 32) | Integer.toUnsignedLong(imageIdx)))) {
            this.sodiumIntel$invokeWriteImage(imageIdx, new VulkanSamplerHeap.ImageSampler(view, sampler, 1));
        }
        if (!this.sodiumIntel$shadow.matchesFlushedSampler(samplerIdx, sampler)
                || (!pendingEmpty && this.pending.containsKey(Integer.toUnsignedLong(samplerIdx)))) {
            this.sodiumIntel$invokeWriteSampler(samplerIdx, sampler);
        }
    }

    @Override
    public long sodiumIntel$descriptorSet() {
        return this.set;
    }
}
