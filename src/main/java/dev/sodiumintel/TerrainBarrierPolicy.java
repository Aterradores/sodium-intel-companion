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
        // Compare distances, not endpoints. Vulkan offsets are nonnegative.
        return offsetA <= offsetB ? Long.compareUnsigned(offsetB - offsetA, lengthA) < 0
                                  : Long.compareUnsigned(offsetA - offsetB, lengthB) < 0;
    }

    public record BarrierMasks(
            long srcStageMask,
            long srcAccessMask,
            long dstStageMask,
            long dstAccessMask,
            boolean scoped) {
    }

    public static final boolean JOIN_REGIONS = Boolean.getBoolean("sodiumintel.experimental.joinRegions");

    // Only within one prevalidated vkCmdCopyBuffer call. Both address streams
    // must be continuous. Do not change the upstream hazard ledger or split points.
    public static int contiguousEnd(List<CopyRegion> regions, int first, int limit) {
        CopyRegion previous = regions.get(first);
        int end = first + 1;
        if (!validRange(previous)) return end;
        while (end < limit) {
            CopyRegion next = regions.get(end);
            if (!validRange(next) || previous.srcOffset + previous.size != next.srcOffset
                    || previous.dstOffset + previous.size != next.dstOffset) break;
            previous = next;
            end++;
        }
        return end;
    }

    public static int contiguousEnd(long[] srcOffsets, long[] dstOffsets, long[] sizes, int first, int limit) {
        long prevSrc = srcOffsets[first];
        long prevDst = dstOffsets[first];
        long prevSize = sizes[first];
        int end = first + 1;
        if (!validRange(prevSrc, prevDst, prevSize)) return end;
        while (end < limit) {
            long nextSrc = srcOffsets[end];
            long nextDst = dstOffsets[end];
            long nextSize = sizes[end];
            if (!validRange(nextSrc, nextDst, nextSize)
                    || prevSrc + prevSize != nextSrc
                    || prevDst + prevSize != nextDst) break;
            prevSrc = nextSrc;
            prevDst = nextDst;
            prevSize = nextSize;
            end++;
        }
        return end;
    }

    private static boolean validRange(CopyRegion r) {
        return validRange(r.srcOffset, r.dstOffset, r.size);
    }

    private static boolean validRange(long srcOffset, long dstOffset, long size) {
        return size > 0 && srcOffset >= 0 && dstOffset >= 0
                && Math.max(srcOffset, dstOffset) <= Long.MAX_VALUE - size;
    }

    public record CopyRegion(long srcOffset, long dstOffset, long size) {
    }

    @FunctionalInterface
    public interface RegionEmitter {
        void emit(long srcBufferHandle, long dstBufferHandle, List<CopyRegion> regions, int fromIndex, int count);
    }

    @FunctionalInterface
    public interface PrimitiveRegionEmitter {
        void emit(long srcBufferHandle, long dstBufferHandle,
                  long[] srcOffsets, long[] dstOffsets, long[] sizes, int fromIndex, int count);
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
        private static final int INITIAL_CAPACITY = 32;
        static final int SHRINK_THRESHOLD = 2048;
        static final int SHRINK_TARGET = 256;
        private long[] pendingSrc = new long[INITIAL_CAPACITY];
        private long[] pendingDst = new long[INITIAL_CAPACITY];
        private long[] pendingSize = new long[INITIAL_CAPACITY];
        private int pendingCount;
        // The tail is inline. Adjacent writes to the same buffer are one exact interval
        // for hazard detection, even if their sources are not adjacent. Never join GPU copies.
        // Stored in flat primitive arrays for zero heap allocations and contiguous L1 scanning.
        private long[] seenBuf = new long[INITIAL_CAPACITY];
        private long[] seenOff = new long[INITIAL_CAPACITY];
        private long[] seenLen = new long[INITIAL_CAPACITY];
        private int seenCount;
        private long tailBuffer, tailOffset, tailLength;
        private long highWater;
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
            remember(dstBufferHandle, dstOffset, length);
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
            return enqueueSecondaryCopy(srcBufferHandle, dstBufferHandle, srcOffset, dstOffset, length,
                    dstUsage, adaptEmitter(regionEmitter), barrierEmitter);
        }

        public boolean enqueueSecondaryCopy(
                long srcBufferHandle,
                long dstBufferHandle,
                long srcOffset,
                long dstOffset,
                long length,
                int dstUsage,
                PrimitiveRegionEmitter regionEmitter,
                BarrierEmitter barrierEmitter) {
            if (!isActive() || !this.hasPrimaryCopy) {
                return false;
            }

            if (overlapsSeenDestination(dstBufferHandle, dstOffset, length)) {
                flushPendingRegions(regionEmitter);
                barrierEmitter.emit(COPY_TO_COPY_BARRIER);
                resetRanges();
            }

            if (this.pendingCount > 0
                    && (this.pendingSrcHandle != srcBufferHandle || this.pendingDstHandle != dstBufferHandle)) {
                flushPendingRegions(regionEmitter);
            }

            if (this.pendingCount == 0) {
                this.pendingSrcHandle = srcBufferHandle;
                this.pendingDstHandle = dstBufferHandle;
            }
            appendPending(srcOffset, dstOffset, length);
            remember(dstBufferHandle, dstOffset, length);
            this.combinedDstUsage |= dstUsage;
            this.copyCount++;
            return true;
        }

        // A rejected secondary can still take the original encoder path. Flush in order
        // and re-establish visibility before that unknown copy, including primary-only batches.
        public void beforeDirectCopy(RegionEmitter regions, BarrierEmitter barriers) {
            beforeDirectCopy(adaptEmitter(regions), barriers);
        }

        public void beforeDirectCopy(PrimitiveRegionEmitter regions, BarrierEmitter barriers) {
            if (!hasPrimaryCopy) return;
            flushPendingRegions(regions);
            barriers.emit(FULL_BARRIER);
            resetRanges();
        }

        public void flushPendingRegions(RegionEmitter regionEmitter) {
            flushPendingRegions(adaptEmitter(regionEmitter));
        }

        public void flushPendingRegions(PrimitiveRegionEmitter regionEmitter) {
            int total = this.pendingCount;
            if (total == 0) {
                return;
            }
            long src = this.pendingSrcHandle;
            long dst = this.pendingDstHandle;
            try {
                for (int offset = 0; offset < total; offset += MAX_REGIONS_PER_CALL) {
                    int count = Math.min(MAX_REGIONS_PER_CALL, total - offset);
                    regionEmitter.emit(src, dst, this.pendingSrc, this.pendingDst, this.pendingSize, offset, count);
                }
            } finally {
                this.pendingCount = 0;
                this.pendingSrcHandle = 0L;
                this.pendingDstHandle = 0L;
            }
        }

        public BarrierMasks end(RegionEmitter regionEmitter, BarrierEmitter barrierEmitter) {
            return end(adaptEmitter(regionEmitter), barrierEmitter);
        }

        public BarrierMasks end(PrimitiveRegionEmitter regionEmitter, BarrierEmitter barrierEmitter) {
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
                this.pendingCount = 0;
                resetRanges();
                shrinkIfOversized();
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

        private void shrinkIfOversized() {
            if (this.pendingSrc.length > SHRINK_THRESHOLD) {
                this.pendingSrc = new long[SHRINK_TARGET];
                this.pendingDst = new long[SHRINK_TARGET];
                this.pendingSize = new long[SHRINK_TARGET];
            }
            if (this.seenBuf.length > SHRINK_THRESHOLD) {
                this.seenBuf = new long[SHRINK_TARGET];
                this.seenOff = new long[SHRINK_TARGET];
                this.seenLen = new long[SHRINK_TARGET];
            }
        }

        int pendingCapacityForTest() {
            return this.pendingSrc.length;
        }

        int seenCapacityForTest() {
            return this.seenBuf.length;
        }

        private static PrimitiveRegionEmitter adaptEmitter(RegionEmitter emitter) {
            return (src, dst, srcOff, dstOff, sizes, fromIndex, count) -> {
                List<CopyRegion> list = new ArrayList<>(fromIndex + count);
                for (int i = 0; i < fromIndex + count; i++) {
                    list.add(i < fromIndex ? null : new CopyRegion(srcOff[i], dstOff[i], sizes[i]));
                }
                emitter.emit(src, dst, list, fromIndex, count);
            };
        }

        private void appendPending(long srcOffset, long dstOffset, long length) {
            int idx = this.pendingCount;
            if (idx == this.pendingSrc.length) {
                int nextCap = this.pendingSrc.length << 1;
                this.pendingSrc = java.util.Arrays.copyOf(this.pendingSrc, nextCap);
                this.pendingDst = java.util.Arrays.copyOf(this.pendingDst, nextCap);
                this.pendingSize = java.util.Arrays.copyOf(this.pendingSize, nextCap);
            }
            this.pendingSrc[idx] = srcOffset;
            this.pendingDst[idx] = dstOffset;
            this.pendingSize[idx] = length;
            this.pendingCount = idx + 1;
        }

        private void resetRanges() {
            this.seenCount = 0;
            tailLength = highWater = tailBuffer = tailOffset = 0;
        }

        private void remember(long handle, long offset, long bytes) {
            if (bytes <= 0) return;
            // Inclusive upper bound, saturated for malformed inputs.
            highWater = Math.max(highWater, offset > Long.MAX_VALUE - (bytes - 1)
                    ? Long.MAX_VALUE : offset + (bytes - 1));
            if (tailLength > 0) {
                if (tailBuffer == handle && offset >= tailOffset && offset - tailOffset == tailLength
                        && bytes <= Long.MAX_VALUE - tailLength) {
                    tailLength += bytes;
                    return;
                }
                int idx = this.seenCount;
                if (idx == this.seenBuf.length) {
                    int nextCap = this.seenBuf.length << 1;
                    this.seenBuf = java.util.Arrays.copyOf(this.seenBuf, nextCap);
                    this.seenOff = java.util.Arrays.copyOf(this.seenOff, nextCap);
                    this.seenLen = java.util.Arrays.copyOf(this.seenLen, nextCap);
                }
                this.seenBuf[idx] = tailBuffer;
                this.seenOff[idx] = tailOffset;
                this.seenLen[idx] = tailLength;
                this.seenCount = idx + 1;
            }
            tailBuffer = handle;
            tailOffset = offset;
            tailLength = bytes;
        }

        private boolean overlapsSeenDestination(long dstBufferHandle, long dstOffset, long length) {
            // Monotonically increasing destinations can bypass the linear scan.
            if (dstOffset > highWater) return false;
            if (tailBuffer == dstBufferHandle && rangesOverlap(tailOffset, tailLength, dstOffset, length)) return true;
            long[] bufs = this.seenBuf;
            long[] offs = this.seenOff;
            long[] lens = this.seenLen;
            for (int i = 0, n = this.seenCount; i < n; i++) {
                if (bufs[i] == dstBufferHandle && rangesOverlap(offs[i], lens[i], dstOffset, length)) {
                    return true;
                }
            }
            return false;
        }
    }
}
