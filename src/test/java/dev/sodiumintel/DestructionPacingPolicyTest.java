package dev.sodiumintel;

import com.mojang.renderpearl.api.device.DeviceType;
import dev.sodiumintel.DestructionPacingPolicy.AsyncBufferDestroyer;
import dev.sodiumintel.DestructionPacingPolicy.PacedBufferQueue;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DestructionPacingPolicyTest {
    private static final long MIB = 1024L * 1024L;

    @Test
    void byteOverflowIsRejectedBeforeMutatingFifo() {
        var queue = new PacedBufferQueue<String>();
        queue.enqueue("first", Long.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, () -> queue.enqueue("overflow", 1));
        assertEquals(Long.MAX_VALUE, queue.pendingBytes());
        assertEquals(1, queue.pendingCount());
        List<String> seen = new ArrayList<>();
        assertEquals(1, queue.drainAll(seen::add));
        assertEquals(List.of("first"), seen);
    }

    @Test
    void onlyPacesLargeBuffersAndCapsByWindowsWddmProfile() {
        assertFalse(DestructionPacingPolicy.shouldPaceBuffer(64 * 1024L));
        assertFalse(DestructionPacingPolicy.shouldPaceBuffer(MIB - 1));
        assertTrue(DestructionPacingPolicy.shouldPaceBuffer(MIB));
        assertTrue(DestructionPacingPolicy.shouldPaceBuffer(128 * MIB));

        var uhd620 = IntelHardware.identify(
                "INTEL", "Intel(R) UHD Graphics 620", "Vulkan",
                "1.3.215 Intel Corporation Intel driver", "31.0.101.2141",
                DeviceType.INTEGRATED, true, 0x5917, 0, new IntelHardware.MemoryTopology(true, false));
        var arcA770 = IntelHardware.identify(
                "INTEL", "Intel(R) Arc(TM) A770 Graphics", "Vulkan",
                "1.4.303 Intel Corporation Intel driver", "32.0.101.6734",
                DeviceType.DISCRETE, true, 0x56A0, 0, new IntelHardware.MemoryTopology(true, false));
        var mesa = IntelHardware.identify(
                "INTEL", "Intel(R) UHD Graphics 620", "Vulkan",
                "1.3.289 Mesa", DeviceType.INTEGRATED, true);

        assertEquals(DestructionPacingPolicy.HARD_PENDING_BYTES_UMA, DestructionPacingPolicy.hardPendingBytesCap(uhd620));
        assertEquals(DestructionPacingPolicy.HARD_PENDING_BYTES_DISCRETE, DestructionPacingPolicy.hardPendingBytesCap(arcA770));
        assertEquals(0L, DestructionPacingPolicy.hardPendingBytesCap(mesa));
    }

    @Test
    void pacesMultipleBuffersAcrossFramesWithinSoftBudget() {
        var queue = new PacedBufferQueue<String>();
        queue.enqueue("a16", 16 * MIB);
        queue.enqueue("b16", 16 * MIB);
        queue.enqueue("c32", 32 * MIB);
        queue.enqueue("d64", 64 * MIB);

        List<String> destroyed = new ArrayList<>();

        int f1 = queue.drainForFrame(32 * MIB, 2, 256 * MIB, destroyed::add);
        assertEquals(2, f1);
        assertEquals(List.of("a16", "b16"), destroyed);
        assertEquals(96 * MIB, queue.pendingBytes());

        destroyed.clear();
        int f2 = queue.drainForFrame(32 * MIB, 2, 256 * MIB, destroyed::add);
        assertEquals(1, f2);
        assertEquals(List.of("c32"), destroyed);
        assertEquals(64 * MIB, queue.pendingBytes());

        destroyed.clear();
        int f3 = queue.drainForFrame(32 * MIB, 2, 256 * MIB, destroyed::add);
        assertEquals(1, f3);
        assertEquals(List.of("d64"), destroyed);
        assertTrue(queue.isEmpty());
        assertEquals(0L, queue.pendingBytes());
    }

    @Test
    void enforcesHardPendingBytesCeilingImmediatelyOnExcess() {
        var queue = new PacedBufferQueue<String>();
        queue.enqueue("b1", 128 * MIB);
        queue.enqueue("b2", 128 * MIB);
        queue.enqueue("b3", 64 * MIB);
        queue.enqueue("b4", 64 * MIB);

        List<String> destroyed = new ArrayList<>();
        int count = queue.drainForFrame(32 * MIB, 2, 128 * MIB, destroyed::add);

        assertEquals(2, count);
        assertEquals(List.of("b1", "b2"), destroyed);
        assertEquals(128 * MIB, queue.pendingBytes());
        assertEquals(2, queue.pendingCount());
    }

    @Test
    void drainsAllImmediatelyOnCloseOrUnloadAndStaysConsistentOnException() {
        var queue = new PacedBufferQueue<String>();
        queue.enqueue("x32", 32 * MIB);
        queue.enqueue("y64", 64 * MIB);
        queue.enqueue("z16", 16 * MIB);

        List<String> destroyed = new ArrayList<>();
        int drained = queue.drainAll(destroyed::add);
        assertEquals(3, drained);
        assertEquals(List.of("x32", "y64", "z16"), destroyed);
        assertTrue(queue.isEmpty());
        assertEquals(0L, queue.pendingBytes());

        queue.enqueue("boom", 32 * MIB);
        queue.enqueue("after", 16 * MIB);
        assertThrows(RuntimeException.class, () -> queue.drainAll(item -> {
            if ("boom".equals(item)) throw new RuntimeException("simulated failure");
        }));
        assertEquals(1, queue.pendingCount());
        assertEquals(16 * MIB, queue.pendingBytes());
    }

    @Test
    void asyncDestroyerProcessesFifoOffThreadDrainsOnUnloadAndJoinsOnClose() {
        List<String> destroyed = Collections.synchronizedList(new ArrayList<>());
        AtomicReference<String> workerThreadName = new AtomicReference<>();

        try (var async = new AsyncBufferDestroyer<String>(item -> {
            workerThreadName.set(Thread.currentThread().getName());
            destroyed.add(item);
        }, null, "test-wddm-destroy")) {
            assertTrue(async.submitBatch(
                    List.of("buf1", "buf2", "buf3"),
                    new long[]{64 * MIB, 128 * MIB, 256 * MIB},
                    256 * MIB));
            async.drainAndWait();
            assertEquals(List.of("buf1", "buf2", "buf3"), destroyed);
            assertEquals("test-wddm-destroy", workerThreadName.get());
            assertTrue(async.isEmpty());
            assertEquals(0L, async.pendingBytes());

            // Worker remains usable after drainAndWait (e.g. joining a new world on same VulkanDevice).
            assertTrue(async.submitBatch(List.of("buf4"), new long[]{32 * MIB}, 256 * MIB));
            async.close();
            assertEquals(List.of("buf1", "buf2", "buf3", "buf4"), destroyed);
            assertTrue(async.isEmpty());
            assertEquals(0L, async.pendingBytes());

            // After close(), submissions return false so callers fall back to synchronous destruction.
            assertFalse(async.submitBatch(List.of("afterClose"), new long[]{16 * MIB}, 256 * MIB));
        }
    }

    @Test
    void asyncDestroyerEnforcesHardCapBackpressureOnRepeatedBursts() throws Exception {
        CountDownLatch firstStarted = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        List<String> destroyed = Collections.synchronizedList(new ArrayList<>());

        try (var async = new AsyncBufferDestroyer<String>(item -> {
            if ("big1".equals(item)) {
                firstStarted.countDown();
                try {
                    assertTrue(releaseFirst.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            destroyed.add(item);
        }, null, "test-wddm-backpressure")) {
            // First burst (512 MiB > 256 MiB hard cap) is accepted immediately because worker was idle.
            assertTrue(async.submitBatch(List.of("big1"), new long[]{512 * MIB}, 256 * MIB));
            assertTrue(firstStarted.await(5, TimeUnit.SECONDS));
            assertEquals(512 * MIB, async.pendingBytes());

            // Second burst while 512 MiB > 256 MiB is still in flight MUST block until first completes.
            AtomicBoolean secondReturned = new AtomicBoolean(false);
            CountDownLatch secondStarted = new CountDownLatch(1);
            Thread submitter = new Thread(() -> {
                secondStarted.countDown();
                boolean ok = async.submitBatch(List.of("big2"), new long[]{128 * MIB}, 256 * MIB);
                if (ok) secondReturned.set(true);
            });
            submitter.start();
            assertTrue(secondStarted.await(5, TimeUnit.SECONDS));

            releaseFirst.countDown();
            submitter.join(5000);
            assertTrue(secondReturned.get());

            async.close();
            assertEquals(List.of("big1", "big2"), destroyed);
            assertEquals(0L, async.pendingBytes());
        }
    }

    @Test
    void asyncDestroyerFallsBackCleanlyAfterWorkerError() {
        AtomicReference<Throwable> captured = new AtomicReference<>();
        try (var async = new AsyncBufferDestroyer<String>(item -> {
            if ("bad".equals(item)) throw new IllegalStateException("vma boom");
        }, captured::set, "test-wddm-error")) {
            assertTrue(async.submitBatch(List.of("bad"), new long[]{64 * MIB}, 256 * MIB));
            async.drainAndWait();
            assertTrue(captured.get() instanceof IllegalStateException);
            assertEquals(0L, async.pendingBytes());
            assertFalse(async.submitBatch(List.of("next"), new long[]{64 * MIB}, 256 * MIB));
        }
    }
}
