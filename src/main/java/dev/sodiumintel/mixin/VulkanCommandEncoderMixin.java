package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuBuffer;
import com.mojang.renderpearl.backend.vulkan.VulkanRenderPass;
import dev.sodiumintel.TerrainBarrierBridge;
import dev.sodiumintel.TerrainBarrierPolicy;
import dev.sodiumintel.VulkanCopyBatchControl;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.KHRSynchronization2;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkMemoryBarrier2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/**
 * Scoped copy-barrier batching for {@code MappedStagingBuffer.flush()} ONLY.
 *
 * <p>Does not alter {@code VulkanCommandEncoder.memoryBarrier} globally: texture uploads,
 * depth/color clears, render pass submissions, and non-batched {@code copyToBuffer} calls keep
 * RenderPearl's full barrier untouched.
 */
@Mixin(value = VulkanCommandEncoder.class, remap = false)
abstract class VulkanCommandEncoderMixin implements VulkanCopyBatchControl {
    @Shadow private VulkanRenderPass currentRenderPass;

    @Unique
    private final TerrainBarrierPolicy.CopyBatchSession sodiumIntel$copyBatch =
            new TerrainBarrierPolicy.CopyBatchSession();

    @WrapOperation(method = "copyToBuffer", at = @At(value = "INVOKE",
            target = "Lcom/mojang/renderpearl/backend/vulkan/VulkanCommandEncoder;memoryBarrier(Lorg/lwjgl/system/MemoryStack;)V"))
    private void sodiumIntel$suppressBatchedCopyBarrier(
            VulkanCommandEncoder instance,
            MemoryStack stack,
            Operation<Void> original,
            @Local(argsOnly = true, ordinal = 1) GpuBufferSlice dst) {
        if (this.sodiumIntel$copyBatch.isActive()) {
            GpuBuffer dstBuf = dst.buffer();
            long dstHandle = dstBuf instanceof VulkanGpuBuffer vkBuf ? vkBuf.vkBuffer() : 0L;
            this.sodiumIntel$copyBatch.recordPrimaryCopy(dstHandle, dst.offset(), dst.length(), dstBuf.usage());
            TerrainBarrierBridge.notePrimaryCopySuppressed();
            return;
        }
        original.call(instance, stack);
    }

    @Override
    public void sodiumIntel$beginCopyBatch() {
        this.sodiumIntel$copyBatch.begin();
    }

    @Override
    public boolean sodiumIntel$isCopyBatchActive() {
        return this.sodiumIntel$copyBatch.isActive();
    }

    @Override
    public boolean sodiumIntel$tryEnqueueSecondaryBatchedCopy(GpuBufferSlice src, GpuBufferSlice dst) {
        if (!this.sodiumIntel$copyBatch.isActive()
                || !this.sodiumIntel$copyBatch.hasPrimaryCopy()
                || this.currentRenderPass != null
                || src == null || dst == null) {
            return false;
        }

        GpuBuffer srcBuf = src.buffer();
        GpuBuffer dstBuf = dst.buffer();
        if (!(srcBuf instanceof VulkanGpuBuffer srcVk) || !(dstBuf instanceof VulkanGpuBuffer dstVk)) {
            return false;
        }
        if (srcVk.isClosed() || dstVk.isClosed()
                || (srcVk.usage() & GpuBuffer.USAGE_COPY_SRC) == 0
                || (dstVk.usage() & GpuBuffer.USAGE_COPY_DST) == 0) {
            return false;
        }
        long length = src.length();
        if (length <= 0L || length != dst.length()
                || src.offset() < 0L || dst.offset() < 0L
                || src.offset() + length > srcVk.size()
                || dst.offset() + length > dstVk.size()) {
            return false;
        }

        boolean queued = this.sodiumIntel$copyBatch.enqueueSecondaryCopy(
                srcVk.vkBuffer(),
                dstVk.vkBuffer(),
                src.offset(),
                dst.offset(),
                length,
                dstVk.usage(),
                this::sodiumIntel$emitCopyRegions,
                masks -> {
                    TerrainBarrierBridge.noteOverlapBarrier();
                    this.sodiumIntel$emitBarrier(masks);
                });
        if (queued) {
            TerrainBarrierBridge.noteSecondaryCopyCoalesced();
        }
        return queued;
    }

    @Override
    public void sodiumIntel$flushPendingBatchedCopies() {
        this.sodiumIntel$copyBatch.flushPendingRegions(this::sodiumIntel$emitCopyRegions);
    }

    @Override
    public void sodiumIntel$endCopyBatch() {
        TerrainBarrierPolicy.BarrierMasks emitted = this.sodiumIntel$copyBatch.end(
                this::sodiumIntel$emitCopyRegions,
                this::sodiumIntel$emitBarrier);
        TerrainBarrierBridge.noteBatchCompleted(emitted);
    }

    @Unique
    private void sodiumIntel$emitCopyRegions(
            long srcVkBuffer,
            long dstVkBuffer,
            List<TerrainBarrierPolicy.CopyRegion> regions,
            int fromIndex,
            int count) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkBufferCopy.Buffer vkRegions = VkBufferCopy.calloc(count, stack);
            for (int i = 0; i < count; i++) {
                TerrainBarrierPolicy.CopyRegion region = regions.get(fromIndex + i);
                vkRegions.get(i)
                        .srcOffset(region.srcOffset())
                        .dstOffset(region.dstOffset())
                        .size(region.size());
            }
            VK12.vkCmdCopyBuffer(
                    ((VulkanCommandEncoderAccess) this).sodiumIntel$commandBuffer(),
                    srcVkBuffer,
                    dstVkBuffer,
                    vkRegions);
            TerrainBarrierBridge.noteMultiRegionCopyCall();
        }
    }

    @Unique
    private void sodiumIntel$emitBarrier(TerrainBarrierPolicy.BarrierMasks masks) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkMemoryBarrier2.Buffer barrier = VkMemoryBarrier2.calloc(1, stack).sType$Default();
            barrier.srcStageMask(masks.srcStageMask());
            barrier.srcAccessMask(masks.srcAccessMask());
            barrier.dstStageMask(masks.dstStageMask());
            barrier.dstAccessMask(masks.dstAccessMask());
            VkDependencyInfo dependency = VkDependencyInfo.calloc(stack).sType$Default();
            dependency.pMemoryBarriers(barrier);
            KHRSynchronization2.vkCmdPipelineBarrier2KHR(
                    ((VulkanCommandEncoderAccess) this).sodiumIntel$commandBuffer(),
                    dependency);
        }
    }
}
