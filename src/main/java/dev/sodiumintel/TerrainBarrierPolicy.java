package dev.sodiumintel;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import org.lwjgl.vulkan.KHRSynchronization2;

import java.util.ArrayList;
import java.util.List;

/**
 * Safe batching and destination-usage-scoped Vulkan synchronization policy for
 * {@code MappedStagingBuffer.flush()} terrain uploads on Intel Vulkan.
 *
 * <p>Bytecode audit of Sodium 0.9.4 and Iris 1.12.3 verified that {@code MappedStagingBuffer} is
 * used exclusively by {@code BufferArena.tryUpload} to populate {@code ArenaAggregator} buffers
 * (usage bitmask {@code 120 = COPY_DST | COPY_SRC | VERTEX | INDEX}). Rather than hardcoding a
 * fixed mask or weakening {@code VulkanCommandEncoder.memoryBarrier} globally, the consolidated
 * flush barrier derives its exact {@code dstStageMask} and {@code dstAccessMask} from the union of
 * {@link GpuBuffer#usage()} bits across every destination buffer written in the batch, falling back
 * to RenderPearl's full {@code ALL_COMMANDS} barrier if any unknown usage bit is encountered.
 */
public final class TerrainBarrierPolicy {
    public static final int MAX_REGIONS_PER_CALL = 256;

    static final int KNOWN_USAGE_MASK =
            GpuBuffer.USAGE_MAP_READ
                    | GpuBuffer.USAGE_MAP_WRITE
                    | GpuBuffer.USAGE_HINT_CLIENT_STORAGE
                    | GpuBuffer.USAGE_COPY_DST
                    | GpuBuffer.USAGE_COPY_SRC
                    | GpuBuffer.USAGE_VERTEX
                    | GpuBuffer.USAGE_INDEX
                    | GpuBuffer.USAGE_UNIFORM
                    | GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER
                    | GpuBuffer.USAGE_INDIRECT_PARAMETERS;

    public static final BarrierMasks FULL_BARRIER = new BarrierMasks(
            KHRSynchronization2.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT_KHR,
            KHRSynchronization2.VK_ACCESS_2_MEMORY_READ_BIT_KHR | KHRSynchronization2.VK_ACCESS_2_MEMORY_WRITE_BIT_KHR,
            KHRSynchronization2.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT_KHR,
            KHRSynchronization2.VK_ACCESS_2_MEMORY_READ_BIT_KHR | KHRSynchronization2.VK_ACCESS_2_MEMORY_WRITE_BIT_KHR,
            false);

    public static final BarrierMasks COPY_TO_COPY_BARRIER = new BarrierMasks(
            KHRSynchronization2.VK_PIPELINE_STAGE_2_COPY_BIT_KHR,
            KHRSynchronization2.VK_ACCESS_2_TRANSFER_WRITE_BIT_KHR,
            KHRSynchronization2.VK_PIPELINE_STAGE_2_COPY_BIT_KHR,
            KHRSynchronization2.VK_ACCESS_2_TRANSFER_READ_BIT_KHR | KHRSynchronization2.VK_ACCESS_2_TRANSFER_WRITE_BIT_KHR,
            true);

    private TerrainBarrierPolicy() {
    }

    /**
     * Computes the exact {@code VkMemoryBarrier2} stage/access masks required to make staging
     * {@code vkCmdCopyBuffer} writes visible to every legal consumer of {@code combinedUsage}.
     */
    public static BarrierMasks forDestinationUsage(int combinedUsage) {
        if (combinedUsage == 0 || (combinedUsage & ~KNOWN_USAGE_MASK) != 0) {
            return FULL_BARRIER;
        }

        // Always keep COPY_BIT -> COPY_BIT (TRANSFER_READ | TRANSFER_WRITE) so subsequent
        // defragmentation/resize copies or later staging writes stay strictly ordered.
        long dstStage = KHRSynchronization2.VK_PIPELINE_STAGE_2_COPY_BIT_KHR;
        long dstAccess = KHRSynchronization2.VK_ACCESS_2_TRANSFER_READ_BIT_KHR
                | KHRSynchronization2.VK_ACCESS_2_TRANSFER_WRITE_BIT_KHR;

        boolean vertex = (combinedUsage & GpuBuffer.USAGE_VERTEX) != 0;
        boolean index = (combinedUsage & GpuBuffer.USAGE_INDEX) != 0;
        if (vertex && index) {
            dstStage |= KHRSynchronization2.VK_PIPELINE_STAGE_2_VERTEX_INPUT_BIT_KHR;
            dstAccess |= KHRSynchronization2.VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT_KHR
                    | KHRSynchronization2.VK_ACCESS_2_INDEX_READ_BIT_KHR;
        } else if (vertex) {
            dstStage |= KHRSynchronization2.VK_PIPELINE_STAGE_2_VERTEX_ATTRIBUTE_INPUT_BIT_KHR;
            dstAccess |= KHRSynchronization2.VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT_KHR;
        } else if (index) {
            dstStage |= KHRSynchronization2.VK_PIPELINE_STAGE_2_INDEX_INPUT_BIT_KHR;
            dstAccess |= KHRSynchronization2.VK_ACCESS_2_INDEX_READ_BIT_KHR;
        }

        if ((combinedUsage & GpuBuffer.USAGE_INDIRECT_PARAMETERS) != 0) {
            dstStage |= KHRSynchronization2.VK_PIPELINE_STAGE_2_DRAW_INDIRECT_BIT_KHR;
            dstAccess |= KHRSynchronization2.VK_ACCESS_2_INDIRECT_COMMAND_READ_BIT_KHR;
        }

        if ((combinedUsage & (GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER)) != 0) {
            dstStage |= KHRSynchronization2.VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT_KHR
                    | KHRSynchronization2.VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT_KHR
                    | KHRSynchronization2.VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT_KHR;
            dstAccess |= KHRSynchronization2.VK_ACCESS_2_UNIFORM_READ_BIT_KHR
                    | KHRSynchronization2.VK_ACCESS_2_SHADER_READ_BIT_KHR;
        }

        if ((combinedUsage & GpuBuffer.USAGE_MAP_READ) != 0) {
            dstStage |= KHRSynchronization2.VK_PIPELINE_STAGE_2_HOST_BIT_KHR;
            dstAccess |= KHRSynchronization2.VK_ACCESS_2_HOST_READ_BIT_KHR;
        }

        return new BarrierMasks(
                KHRSynchronization2.VK_PIPELINE_STAGE_2_COPY_BIT_KHR,
                KHRSynchronization2.VK_ACCESS_2_TRANSFER_WRITE_BIT_KHR,
                dstStage,
                dstAccess,
                true);
    }

    public static boolean rangesOverlap(long offsetA, long lengthA, long offsetB, long lengthB) {
        if (lengthA <= 0L || lengthB <= 0L) return false;
        return offsetA < offsetB + lengthB && offsetB < offsetA + lengthA;
    }

    public record BarrierMasks(
            long srcStageMask,
            long srcAccessMask,
            long dstStageMask,
            long dstAccessMask,
            boolean scoped) {
    }

    public record CopyRegion(long srcOffset, long dstOffset, long size) {
    }

    @FunctionalInterface
    public interface RegionEmitter {
        void emit(long srcBufferHandle, long dstBufferHandle, List<CopyRegion> regions, int fromIndex, int count);
    }

    @FunctionalInterface
    public interface BarrierEmitter {
        void emit(BarrierMasks masks);
    }

    /**
     * Pure-Java batching state machine used by {@code VulkanCommandEncoderMixin} during
     * {@code MappedStagingBuffer.flush()}.
     *
     * <p>Copy #1 goes through RenderPearl's normal {@code copyToBuffer} path (preserving any
     * upstream pre-copy hook such as Iris's {@code iris$syncBufferTransfer} once per flush while
     * suppressing RenderPearl's trailing {@code ALL_COMMANDS} barrier). Subsequent disjoint copies
     * in the same flush are coalesced into multi-region {@code vkCmdCopyBuffer} batches, and
     * {@link #end} guarantees a single consolidated barrier even on early exit or exception.
     */
    public static final class CopyBatchSession {
        private final List<CopyRegion> pendingRegions = new ArrayList<>();
        private final List<DstRange> seenRanges = new ArrayList<>();
        private int depth;
        private boolean hasPrimaryCopy;
        private int combinedDstUsage;
        private int copyCount;
        private long pendingSrcHandle;
        private long pendingDstHandle;

        public void begin() {
            this.depth++;
        }

        public boolean isActive() {
            return this.depth > 0;
        }

        public boolean hasPrimaryCopy() {
            return this.hasPrimaryCopy;
        }

        public int copyCount() {
            return this.copyCount;
        }

        public void recordPrimaryCopy(long dstBufferHandle, long dstOffset, long length, int dstUsage) {
            this.hasPrimaryCopy = true;
            this.combinedDstUsage |= dstUsage;
            this.copyCount++;
            this.seenRanges.add(new DstRange(dstBufferHandle, dstOffset, length));
        }

        public boolean enqueueSecondaryCopy(
                long srcBufferHandle,
                long dstBufferHandle,
                long srcOffset,
                long dstOffset,
                long length,
                int dstUsage,
                RegionEmitter regionEmitter,
                BarrierEmitter barrierEmitter) {
            if (!isActive() || !this.hasPrimaryCopy) {
                return false;
            }

            if (overlapsSeenDestination(dstBufferHandle, dstOffset, length)) {
                flushPendingRegions(regionEmitter);
                barrierEmitter.emit(COPY_TO_COPY_BARRIER);
                this.seenRanges.clear();
            }

            if (!this.pendingRegions.isEmpty()
                    && (this.pendingSrcHandle != srcBufferHandle || this.pendingDstHandle != dstBufferHandle)) {
                flushPendingRegions(regionEmitter);
            }

            if (this.pendingRegions.isEmpty()) {
                this.pendingSrcHandle = srcBufferHandle;
                this.pendingDstHandle = dstBufferHandle;
            }
            this.pendingRegions.add(new CopyRegion(srcOffset, dstOffset, length));
            this.seenRanges.add(new DstRange(dstBufferHandle, dstOffset, length));
            this.combinedDstUsage |= dstUsage;
            this.copyCount++;
            return true;
        }

        public void flushPendingRegions(RegionEmitter regionEmitter) {
            int total = this.pendingRegions.size();
            if (total == 0) {
                return;
            }
            long src = this.pendingSrcHandle;
            long dst = this.pendingDstHandle;
            try {
                for (int offset = 0; offset < total; offset += MAX_REGIONS_PER_CALL) {
                    int count = Math.min(MAX_REGIONS_PER_CALL, total - offset);
                    regionEmitter.emit(src, dst, this.pendingRegions, offset, count);
                }
            } finally {
                this.pendingRegions.clear();
                this.pendingSrcHandle = 0L;
                this.pendingDstHandle = 0L;
            }
        }

        public BarrierMasks end(RegionEmitter regionEmitter, BarrierEmitter barrierEmitter) {
            if (this.depth <= 0) {
                return null;
            }
            this.depth--;
            if (this.depth > 0) {
                return null;
            }

            int recordedCopies = this.copyCount;
            int usage = this.combinedDstUsage;
            BarrierMasks emitted = null;
            try {
                flushPendingRegions(regionEmitter);
            } finally {
                this.pendingRegions.clear();
                this.seenRanges.clear();
                this.hasPrimaryCopy = false;
                this.combinedDstUsage = 0;
                this.copyCount = 0;
                this.pendingSrcHandle = 0L;
                this.pendingDstHandle = 0L;
                if (recordedCopies > 0) {
                    emitted = forDestinationUsage(usage);
                    barrierEmitter.emit(emitted);
                }
            }
            return emitted;
        }

        private boolean overlapsSeenDestination(long dstBufferHandle, long dstOffset, long length) {
            for (int i = 0, n = this.seenRanges.size(); i < n; i++) {
                DstRange range = this.seenRanges.get(i);
                if (range.bufferHandle() == dstBufferHandle
                        && rangesOverlap(range.offset(), range.length(), dstOffset, length)) {
                    return true;
                }
            }
            return false;
        }

        private record DstRange(long bufferHandle, long offset, long length) {
        }
    }
}
