package dev.sodiumintel;

import com.mojang.renderpearl.api.buffers.GpuBufferSlice;

/**
 * Internal bridge implemented by {@code VulkanCommandEncoderMixin} for scoped copy-barrier
 * batching inside {@code MappedStagingBuffer.flush()}.
 */
public interface VulkanCopyBatchControl {
    void sodiumIntel$beginCopyBatch();

    boolean sodiumIntel$isCopyBatchActive();

    boolean sodiumIntel$tryEnqueueSecondaryBatchedCopy(GpuBufferSlice src, GpuBufferSlice dst);

    void sodiumIntel$flushPendingBatchedCopies();

    void sodiumIntel$endCopyBatch();
}
