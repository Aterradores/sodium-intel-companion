package dev.sodiumintel;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import dev.sodiumintel.TerrainBarrierPolicy.BarrierMasks;
import dev.sodiumintel.TerrainBarrierPolicy.CopyBatchSession;
import dev.sodiumintel.TerrainBarrierPolicy.CopyRegion;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.KHRSynchronization2;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerrainBarrierPolicyTest {
    private static final int SODIUM_ARENA_USAGE =
            GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_COPY_SRC | GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_INDEX;

    @Test
    void selectsScopedMasksForSodiumArenaAndIndividualUsageBits() {
        BarrierMasks arena = TerrainBarrierPolicy.forDestinationUsage(SODIUM_ARENA_USAGE);
        assertTrue(arena.scoped());
        assertEquals(KHRSynchronization2.VK_PIPELINE_STAGE_2_COPY_BIT_KHR, arena.srcStageMask());
        assertEquals(KHRSynchronization2.VK_ACCESS_2_TRANSFER_WRITE_BIT_KHR, arena.srcAccessMask());
        assertEquals(
                KHRSynchronization2.VK_PIPELINE_STAGE_2_COPY_BIT_KHR
                        | KHRSynchronization2.VK_PIPELINE_STAGE_2_VERTEX_INPUT_BIT_KHR,
                arena.dstStageMask());
        assertEquals(
                KHRSynchronization2.VK_ACCESS_2_TRANSFER_READ_BIT_KHR
                        | KHRSynchronization2.VK_ACCESS_2_TRANSFER_WRITE_BIT_KHR
                        | KHRSynchronization2.VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT_KHR
                        | KHRSynchronization2.VK_ACCESS_2_INDEX_READ_BIT_KHR,
                arena.dstAccessMask());

        BarrierMasks vertexOnly = TerrainBarrierPolicy.forDestinationUsage(GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_VERTEX);
        assertTrue(vertexOnly.scoped());
        assertEquals(
                KHRSynchronization2.VK_PIPELINE_STAGE_2_COPY_BIT_KHR
                        | KHRSynchronization2.VK_PIPELINE_STAGE_2_VERTEX_ATTRIBUTE_INPUT_BIT_KHR,
                vertexOnly.dstStageMask());
        assertEquals(
                KHRSynchronization2.VK_ACCESS_2_TRANSFER_READ_BIT_KHR
                        | KHRSynchronization2.VK_ACCESS_2_TRANSFER_WRITE_BIT_KHR
                        | KHRSynchronization2.VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT_KHR,
                vertexOnly.dstAccessMask());

        BarrierMasks indexOnly = TerrainBarrierPolicy.forDestinationUsage(GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_INDEX);
        assertTrue(indexOnly.scoped());
        assertEquals(
                KHRSynchronization2.VK_PIPELINE_STAGE_2_COPY_BIT_KHR
                        | KHRSynchronization2.VK_PIPELINE_STAGE_2_INDEX_INPUT_BIT_KHR,
                indexOnly.dstStageMask());
        assertEquals(
                KHRSynchronization2.VK_ACCESS_2_TRANSFER_READ_BIT_KHR
                        | KHRSynchronization2.VK_ACCESS_2_TRANSFER_WRITE_BIT_KHR
                        | KHRSynchronization2.VK_ACCESS_2_INDEX_READ_BIT_KHR,
                indexOnly.dstAccessMask());

        BarrierMasks indirectAndUniform = TerrainBarrierPolicy.forDestinationUsage(
                GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_INDIRECT_PARAMETERS
                        | GpuBuffer.USAGE_UNIFORM | GpuBuffer.USAGE_UNIFORM_TEXEL_BUFFER | GpuBuffer.USAGE_MAP_READ);
        assertTrue(indirectAndUniform.scoped());
        assertTrue((indirectAndUniform.dstStageMask() & KHRSynchronization2.VK_PIPELINE_STAGE_2_DRAW_INDIRECT_BIT_KHR) != 0);
        assertTrue((indirectAndUniform.dstAccessMask() & KHRSynchronization2.VK_ACCESS_2_INDIRECT_COMMAND_READ_BIT_KHR) != 0);
        assertTrue((indirectAndUniform.dstStageMask() & KHRSynchronization2.VK_PIPELINE_STAGE_2_VERTEX_SHADER_BIT_KHR) != 0);
        assertTrue((indirectAndUniform.dstStageMask() & KHRSynchronization2.VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT_KHR) != 0);
        assertTrue((indirectAndUniform.dstStageMask() & KHRSynchronization2.VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT_KHR) != 0);
        assertTrue((indirectAndUniform.dstAccessMask() & KHRSynchronization2.VK_ACCESS_2_UNIFORM_READ_BIT_KHR) != 0);
        assertTrue((indirectAndUniform.dstAccessMask() & KHRSynchronization2.VK_ACCESS_2_SHADER_READ_BIT_KHR) != 0);
        assertTrue((indirectAndUniform.dstStageMask() & KHRSynchronization2.VK_PIPELINE_STAGE_2_HOST_BIT_KHR) != 0);
        assertTrue((indirectAndUniform.dstAccessMask() & KHRSynchronization2.VK_ACCESS_2_HOST_READ_BIT_KHR) != 0);
    }

    @Test
    void fallsBackToFullBarrierOnZeroOrUnknownUsageBits() {
        assertEquals(TerrainBarrierPolicy.FULL_BARRIER, TerrainBarrierPolicy.forDestinationUsage(0));
        assertFalse(TerrainBarrierPolicy.forDestinationUsage(0).scoped());

        int unknownFutureUsage = SODIUM_ARENA_USAGE | (1 << 15);
        assertEquals(TerrainBarrierPolicy.FULL_BARRIER, TerrainBarrierPolicy.forDestinationUsage(unknownFutureUsage));
        assertFalse(TerrainBarrierPolicy.forDestinationUsage(unknownFutureUsage).scoped());
    }

    @Test
    void batchesDisjointCopiesIntoMultiRegionCallsAndEmitsSingleConsolidatedBarrier() {
        var session = new CopyBatchSession();
        List<String> events = new ArrayList<>();

        session.begin();
        assertTrue(session.isActive());
        // Secondary cannot enqueue before primary copy #1 has established pre-copy sync.
        assertFalse(session.enqueueSecondaryCopy(10L, 100L, 0, 0, 64, SODIUM_ARENA_USAGE,
                (s, d, r, o, c) -> events.add("copy"), m -> events.add("barrier")));

        session.recordPrimaryCopy(100L, 0, 64, GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_VERTEX);
        assertTrue(session.enqueueSecondaryCopy(10L, 100L, 64, 64, 128, GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_VERTEX,
                (s, d, r, o, c) -> events.add("copy:" + s + "->" + d + ":" + c),
                m -> events.add("barrier:" + m.scoped())));
        assertTrue(session.enqueueSecondaryCopy(10L, 100L, 192, 256, 64, GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_VERTEX,
                (s, d, r, o, c) -> events.add("copy:" + s + "->" + d + ":" + c),
                m -> events.add("barrier:" + m.scoped())));
        // Switching destination buffer flushes the 2 coalesced copies to buffer 100 first.
        assertTrue(session.enqueueSecondaryCopy(10L, 200L, 256, 0, 32, GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_INDEX,
                (s, d, r, o, c) -> events.add("copy:" + s + "->" + d + ":" + c),
                m -> events.add("barrier:" + m.scoped())));

        BarrierMasks finalMasks = session.end(
                (s, d, r, o, c) -> events.add("copy:" + s + "->" + d + ":" + c),
                m -> events.add("final:" + m.scoped() + ":" + m.dstStageMask()));

        assertFalse(session.isActive());
        assertEquals(0, session.copyCount());
        assertTrue(finalMasks.scoped());
        // Union of VERTEX + INDEX collapses to VERTEX_INPUT_BIT_KHR + COPY_BIT_KHR.
        assertEquals(
                KHRSynchronization2.VK_PIPELINE_STAGE_2_COPY_BIT_KHR
                        | KHRSynchronization2.VK_PIPELINE_STAGE_2_VERTEX_INPUT_BIT_KHR,
                finalMasks.dstStageMask());
        assertEquals(List.of(
                "copy:10->100:2",
                "copy:10->200:1",
                "final:true:" + finalMasks.dstStageMask()), events);
    }

    @Test
    void insertsDefensiveCopyToCopyBarrierOnOverlappingDestinationRange() {
        var session = new CopyBatchSession();
        List<String> events = new ArrayList<>();

        session.begin();
        session.recordPrimaryCopy(100L, 0, 128, SODIUM_ARENA_USAGE);
        // Disjoint: [128, 256)
        assertTrue(session.enqueueSecondaryCopy(10L, 100L, 128, 128, 128, SODIUM_ARENA_USAGE,
                (s, d, r, o, c) -> events.add("copy:" + c),
                m -> events.add("overlap:" + (m == TerrainBarrierPolicy.COPY_TO_COPY_BARRIER))));
        // Overlapping with [128, 256): [200, 264)
        assertTrue(session.enqueueSecondaryCopy(10L, 100L, 256, 200, 64, SODIUM_ARENA_USAGE,
                (s, d, r, o, c) -> events.add("copy:" + c),
                m -> events.add("overlap:" + (m == TerrainBarrierPolicy.COPY_TO_COPY_BARRIER))));

        session.end(
                (s, d, r, o, c) -> events.add("copy:" + c),
                m -> events.add("final:" + m.scoped()));

        assertEquals(List.of("copy:1", "overlap:true", "copy:1", "final:true"), events);
    }

    @Test
    void chunksLargeMultiRegionBatchesAndSkipsBarrierWhenEmpty() {
        var session = new CopyBatchSession();
        List<Integer> chunkCounts = new ArrayList<>();
        List<BarrierMasks> barriers = new ArrayList<>();

        // Empty batch emits 0 barriers.
        session.begin();
        assertNull(session.end((s, d, r, o, c) -> chunkCounts.add(c), barriers::add));
        assertTrue(chunkCounts.isEmpty());
        assertTrue(barriers.isEmpty());

        // 300 secondary copies chunk into 256 + 44 regions.
        session.begin();
        session.recordPrimaryCopy(100L, 0, 16, SODIUM_ARENA_USAGE);
        for (int i = 1; i <= 300; i++) {
            assertTrue(session.enqueueSecondaryCopy(10L, 100L, i * 16L, i * 16L, 16L, SODIUM_ARENA_USAGE,
                    (s, d, r, o, c) -> chunkCounts.add(c), barriers::add));
        }
        session.end((s, d, r, o, c) -> chunkCounts.add(c), barriers::add);

        assertEquals(List.of(TerrainBarrierPolicy.MAX_REGIONS_PER_CALL, 44), chunkCounts);
        assertEquals(1, barriers.size());
        assertTrue(barriers.getFirst().scoped());
    }

    @Test
    void guaranteesBarrierAndCleanResetOnExceptionOrEarlyExitAndNestedBatches() {
        var session = new CopyBatchSession();
        List<BarrierMasks> barriers = new ArrayList<>();

        // Simulate try/finally when mid-flush throws after copy #1 + #2.
        session.begin();
        try {
            session.recordPrimaryCopy(100L, 0, 64, SODIUM_ARENA_USAGE);
            session.enqueueSecondaryCopy(10L, 100L, 64, 64, 64, SODIUM_ARENA_USAGE,
                    (s, d, r, o, c) -> {}, barriers::add);
            throw new IllegalStateException("simulated flush abort");
        } catch (IllegalStateException expected) {
            // Ignored after finally verification below.
        } finally {
            // Even if emitting secondary regions fails, barrier MUST still fire for primary copy #1!
            assertThrows(RuntimeException.class, () -> session.end(
                    (s, d, r, o, c) -> {
                        throw new RuntimeException("simulated emit failure");
                    },
                    barriers::add));
        }
        assertFalse(session.isActive());
        assertEquals(0, session.copyCount());
        assertEquals(1, barriers.size());
        assertTrue(barriers.getFirst().scoped());

        // Nested begin/end only emits on outermost end.
        barriers.clear();
        session.begin();
        session.begin();
        session.recordPrimaryCopy(100L, 0, 32, SODIUM_ARENA_USAGE);
        assertNull(session.end((s, d, r, o, c) -> {}, barriers::add));
        assertTrue(session.isActive());
        assertTrue(barriers.isEmpty());
        BarrierMasks outer = session.end((s, d, r, o, c) -> {}, barriers::add);
        assertFalse(session.isActive());
        assertTrue(outer.scoped());
        assertEquals(1, barriers.size());
    }
}
