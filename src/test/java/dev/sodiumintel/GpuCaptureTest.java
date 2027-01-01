package dev.sodiumintel;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;

import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.vulkan.VK10.*;

class GpuCaptureTest {
    @AfterEach
    void cleanup() {
        GpuCapture.resetTestState();
    }

    static final class FakeDispatch implements GpuCapture.Dispatch {
        long nextPool = 0xCAFE0001L;
        int createCalls, resetCalls, writeCalls, readCalls, destroyCalls;
        int readResult = VK_SUCCESS;
        long availability = 1L;
        long tickBase = 1000L;
        long tickStep = 12L;
        final List<Long> destroyedHandles = new ArrayList<>();

        @Override
        public long createQueryPool(VkDevice vk, int queryCount) {
            createCalls++;
            return nextPool;
        }

        @Override
        public void resetQueryPool(VkCommandBuffer cmd, long pool, int firstQuery, int queryCount) {
            resetCalls++;
        }

        @Override
        public void writeTimestamp(VkCommandBuffer cmd, int stage, long pool, int query) {
            writeCalls++;
        }

        @Override
        public int getQueryPoolResults(VkDevice vk, long pool, int firstQuery, int queryCount, LongBuffer dst) {
            readCalls++;
            if (readResult == VK_SUCCESS) {
                for (int i = 0; i < queryCount; i++) {
                    dst.put(i * 2, tickBase + (firstQuery + i) * tickStep);
                    dst.put(i * 2 + 1, availability);
                }
            }
            return readResult;
        }

        @Override
        public void destroyQueryPool(VkDevice vk, long pool) {
            destroyCalls++;
            destroyedHandles.add(pool);
        }
    }

    @Test void unsupported() {
        assertFalse(GpuCapture.supported(0, 1));
        assertFalse(GpuCapture.supported(65, 1));
        assertFalse(GpuCapture.supported(64, Float.NaN));
        assertFalse(GpuCapture.supported(48, 0));
    }

    @Test void wrapsAtValidBits() {
        assertEquals(12, GpuCapture.elapsed((1L << 36) - 3, 3, 36, 2, 100));
        assertEquals(4, GpuCapture.elapsed(-2, 2, 64, 1, 100));
        assertEquals(4, GpuCapture.elapsed(Long.MAX_VALUE - 1, Long.MIN_VALUE + 2, 64, 1, 100));
        assertEquals(-1, GpuCapture.elapsed(8, 9, 36, 1, 1L << 36));
    }

    @Test void onlyRetireCompleted() {
        var s = new GpuCapture.Slot(1);
        assertFalse(s.ready(42));
        s.id = 42;
        assertFalse(s.ready(42));
        s.sealed = true;
        assertFalse(s.ready(41));
        assertFalse(s.ready(42));
        s.accept(42, 0);
        assertTrue(s.ready(42));
        s.clear();
        assertFalse(s.ready(100));
    }

    @Test void lateAvailabilityIsBounded() {
        var s = new GpuCapture.Slot(2);
        for (int i = 0; i < 3; i++) assertTrue(GpuCapture.retry(s));
        assertFalse(GpuCapture.retry(s));
        s.clear();
        assertTrue(GpuCapture.retry(s));
    }

    @Test void reserveClosingMarks() {
        assertTrue(GpuCapture.hasRoom(60, 2));
        assertFalse(GpuCapture.hasRoom(61, 3));
        assertFalse(GpuCapture.hasRoom(63, 1));
    }

    @Test void abandonedOrFailedGenerationCannotRetire() {
        var s = new GpuCapture.Slot(0);
        s.id = 14; s.generation = 20;
        s.accept(14, 0);
        s.sealed = true;
        s.accept(13, 0);
        s.accept(14, -4);
        assertFalse(s.ready(Long.MAX_VALUE));
        assertTrue(GpuCapture.pending(s, 20));
        assertFalse(GpuCapture.pending(s, 21));
        s.accept(14, 0);
        assertTrue(s.ready(14));
        s.clear();
        s.id = 15; s.sealed = true;
        assertFalse(s.ready(20));
    }

    @Test void modularClockRejectsAmbiguousWindow() {
        assertEquals(-1, GpuCapture.elapsed(0, 7, 36, 1, 1L << 36));
        assertEquals(250, GpuCapture.elapsed(-2, 1, 36, 83.333f, 1000));
    }

    @Test void lazyBlocksAndSnapshotIsolation() {
        var r = new GpuCapture.Run(2);
        assertNull(r.values[1]);
        r.event("arena", 1, 2, 3, 4, 5, 6, 7);
        var copy = r.snapshot();
        r.event("arena", 2, 3, 4, 5, 6, 7, 8);
        assertEquals("arena,1,2,3,4,5,6,7", copy.get(1));
        assertEquals(4, copy.size());
    }

    @Test void thresholds() {
        assertEquals(0, GpuCapture.spike(49999999));
        for (int ms : new int[]{50, 100, 250, 500, 1000}) assertEquals(ms, GpuCapture.spike(ms * 1000000L));
    }

    @Test void boundedHistory() {
        var r = new GpuCapture.Run(1);
        r.event("clock", 0, 0, 0, -1, -1, 36, 42);
        for (int i = 0; i < GpuCapture.Run.LIMIT + 2; i++) r.event("frame", i, 0, 0, 0, -1, 0, 0);
        var rows = r.snapshot();
        assertEquals(GpuCapture.Run.LIMIT + 4, rows.size());
        assertTrue(rows.get(1).startsWith("clock,"));
        assertTrue(rows.get(2).startsWith("frame,2,"));
        assertTrue(rows.getLast().endsWith(",2"));
    }

    @Test void normalShutdownDestroysPoolExactlyOnce() {
        Object dev = new Object(), cmd = new Object();
        long queue = 0x1234L;
        var fake = new FakeDispatch();
        var run = new GpuCapture.Run(60);
        var cap = new GpuCapture(dev, null, queue, 0, 36, 83.333f, true, fake);
        GpuCapture.testExportOverride = (p, payload) -> {};
        GpuCapture.installTestOwner(cap, run);

        Object initCmd = new Object();
        GpuCapture.beginInitInternal(dev, null, initCmd, 2);
        GpuCapture.beginInternal(dev, null, cmd, 2, 0x99L, false);
        long t = GpuCapture.openScope("cutout");
        assertNotEquals(0L, t);
        GpuCapture.closeScope("cutout", t);
        GpuCapture.endInitInternal(dev, initCmd);
        GpuCapture.endInternal(dev, cmd);

        GpuCapture.beforeSubmitInternal(dev, 2);
        GpuCapture.enteringSubmitInternal(queue);
        GpuCapture.submittedInternal(queue, VK_SUCCESS, System.nanoTime());

        GpuCapture.closingInternal(dev);
        GpuCapture.idleInternal(queue, VK_SUCCESS);
        GpuCapture.destroyInternal(dev);
        // Repeat destroy must be a no-op.
        GpuCapture.destroyInternal(dev);

        assertEquals(1, fake.destroyCalls);
        assertEquals(2, fake.readCalls); // init slot + regular slot
        assertEquals(1, cap.destroyedPools);
        assertEquals(0, cap.unreleasedPools);
    }

    private static Object getInitCmdRef(GpuCapture cap) {
        // Helper to fetch active init cmdRef in unit tests without reflection.
        for (int i = 0; i < GpuCapture.INIT_COUNT; i++) {
            // Find non-zero init slot if needed; in normalShutdownDestroysPoolExactlyOnce we pass explicit ref below.
        }
        return null;
    }

    @Test void missingIdleHookWithInFlightCommandsRefusesPrematurePoolDestruction() {
        Object dev = new Object(), cmd = new Object();
        long queue = 0x5555L;
        var fake = new FakeDispatch();
        var run = new GpuCapture.Run(60);
        var cap = new GpuCapture(dev, null, queue, 0, 36, 83.333f, false, fake);
        GpuCapture.testExportOverride = (p, payload) -> {};
        GpuCapture.installTestOwner(cap, run);

        GpuCapture.beginInternal(dev, null, cmd, 7, 0x99L, false);
        GpuCapture.endInternal(dev, cmd);
        GpuCapture.beforeSubmitInternal(dev, 7);
        GpuCapture.enteringSubmitInternal(queue);
        GpuCapture.submittedInternal(queue, VK_SUCCESS, System.nanoTime());
        assertTrue(cap.hasSubmittedInFlight());

        // Teardown occurs WITHOUT idle() hook firing (or failed waitIdle) while submit 7 is still in flight.
        GpuCapture.closingInternal(dev);
        GpuCapture.destroyInternal(dev);

        assertEquals(0, fake.destroyCalls, "Must not destroy query pool while submitted commands remain in flight");
        assertEquals(0, fake.readCalls, "Must not read unconfirmed in-flight queries on unconfirmed teardown");
        assertEquals(1, cap.unreleasedPools);
    }

    @Test void missingIdleHookWithZeroInFlightCommandsReleasesPoolSafely() {
        Object dev = new Object(), cmd = new Object();
        long queue = 0x6666L;
        var fake = new FakeDispatch();
        var run = new GpuCapture.Run(60);
        var cap = new GpuCapture(dev, null, queue, 0, 36, 83.333f, false, fake);
        GpuCapture.testExportOverride = (p, payload) -> {};
        GpuCapture.installTestOwner(cap, run);

        // Submit 3 completes normally before teardown; no subsequent commands are submitted.
        GpuCapture.beginInternal(dev, null, cmd, 3, 0x99L, false);
        GpuCapture.endInternal(dev, cmd);
        GpuCapture.beforeSubmitInternal(dev, 3);
        GpuCapture.enteringSubmitInternal(queue);
        GpuCapture.submittedInternal(queue, VK_SUCCESS, System.nanoTime());
        GpuCapture.retireInternal(dev, 3);
        assertFalse(cap.hasSubmittedInFlight());

        // Even if idle hook does not fire during close, zero commands reference the pool in flight.
        GpuCapture.closingInternal(dev);
        GpuCapture.destroyInternal(dev);

        assertEquals(1, fake.destroyCalls, "Idle pool with zero in-flight submissions must not leak");
        assertEquals(1, cap.destroyedPools);
        assertEquals(0, cap.unreleasedPools);
    }

    @Test void deviceLostAbortsReadsAndAllowsChildPoolCleanup() {
        Object dev = new Object(), cmd1 = new Object(), cmd2 = new Object();
        long queue = 0x7777L;
        var fake = new FakeDispatch();
        var run = new GpuCapture.Run(60);
        var cap = new GpuCapture(dev, null, queue, 0, 36, 83.333f, false, fake);
        GpuCapture.testExportOverride = (p, payload) -> {};
        GpuCapture.installTestOwner(cap, run);

        GpuCapture.beginInternal(dev, null, cmd1, 4, 0x99L, false);
        GpuCapture.endInternal(dev, cmd1);
        GpuCapture.beforeSubmitInternal(dev, 4);
        GpuCapture.enteringSubmitInternal(queue);
        GpuCapture.submittedInternal(queue, VK_SUCCESS, System.nanoTime());

        // Submission 5 suffers VK_ERROR_DEVICE_LOST.
        GpuCapture.beginInternal(dev, null, cmd2, 5, 0x99L, false);
        GpuCapture.endInternal(dev, cmd2);
        GpuCapture.beforeSubmitInternal(dev, 5);
        GpuCapture.enteringSubmitInternal(queue);
        GpuCapture.submittedInternal(queue, VK_ERROR_DEVICE_LOST, System.nanoTime());

        // Subsequent retire or teardown must perform ZERO query reads after device loss.
        GpuCapture.retireInternal(dev, 10);
        assertEquals(0, fake.readCalls);

        GpuCapture.closingInternal(dev);
        GpuCapture.destroyInternal(dev);
        assertEquals(0, fake.readCalls);
        assertEquals(1, fake.destroyCalls, "Vulkan requires destroying child VkQueryPool on lost device before vkDestroyDevice");
    }

    @Test void exceptionBeforeSubmissionReclaimsAbandonedSlotAndCursorSkipsBusySlot() {
        Object dev = new Object();
        long queue = 0x8888L;
        var fake = new FakeDispatch();
        var run = new GpuCapture.Run(60);
        var cap = new GpuCapture(dev, null, queue, 0, 36, 83.333f, false, fake);
        GpuCapture.testExportOverride = (p, payload) -> {};
        GpuCapture.installTestOwner(cap, run);

        // Slot 0 sealed for id=2, but Java exception occurs before enteringSubmit/vkQueueSubmit2KHR.
        Object cmdAborted = new Object();
        GpuCapture.beginInternal(dev, null, cmdAborted, 2, 0x99L, false);
        GpuCapture.endInternal(dev, cmdAborted);

        // Next submission id=3 proceeds normally while slot 0 is still awaiting timeline confirmation.
        Object cmd3 = new Object();
        GpuCapture.beginInternal(dev, null, cmd3, 3, 0x99L, false);
        GpuCapture.endInternal(dev, cmd3);
        GpuCapture.beforeSubmitInternal(dev, 3);
        GpuCapture.enteringSubmitInternal(queue);
        GpuCapture.submittedInternal(queue, VK_SUCCESS, System.nanoTime());

        // Make slot 1 return VK_NOT_READY once so it stays occupied while other slots remain free.
        fake.readResult = VK_NOT_READY;
        GpuCapture.retireInternal(dev, 3);
        assertEquals(1, cap.abandonedSlots, "Never-submitted slot 0 must be reclaimed once timeline passes id=2");

        // Even with slot 1 busy on retry, cursor scans to free slots without dropping.
        int droppedBefore = run.dropped;
        Object cmd4 = new Object();
        GpuCapture.beginInternal(dev, null, cmd4, 4, 0x99L, false);
        GpuCapture.endInternal(dev, cmd4);
        assertEquals(droppedBefore, run.dropped);
    }

    @Test void crossRunInFlightSlotRetiresCleanlyBetweenRuns() {
        Object dev = new Object(), cmd1 = new Object(), cmd2 = new Object();
        long queue = 0x9999L;
        var fake = new FakeDispatch();
        var run1 = new GpuCapture.Run(60);
        var cap = new GpuCapture(dev, null, queue, 0, 36, 83.333f, false, fake);
        GpuCapture.testExportOverride = (p, payload) -> {};
        GpuCapture.installTestOwner(cap, run1);

        // Fill all 12 slots in run1, seal them, then finish run1 BEFORE submit/retire happens!
        Object[] cmds = new Object[GpuCapture.COUNT];
        for (int i = 0; i < GpuCapture.COUNT; i++) {
            cmds[i] = new Object();
            GpuCapture.beginInternal(dev, null, cmds[i], 10 + i, 0x99L, false);
            GpuCapture.endInternal(dev, cmds[i]);
        }
        GpuCapture.finish(); // run is now null!
        assertNull(GpuCapture.currentRunForTest());

        // Now encoder submits and retires 10..21 while no run is active.
        for (int i = 0; i < GpuCapture.COUNT; i++) {
            GpuCapture.beforeSubmitInternal(dev, 10 + i);
            GpuCapture.enteringSubmitInternal(queue);
            GpuCapture.submittedInternal(queue, VK_SUCCESS, System.nanoTime());
        }
        GpuCapture.retireInternal(dev, 30);

        // Start Run 2: all 12 slots must be free and usable with zero drops!
        var run2 = new GpuCapture.Run(60);
        GpuCapture.installTestOwner(cap, run2);
        GpuCapture.beginInternal(dev, null, cmd2, 31, 0x99L, false);
        GpuCapture.endInternal(dev, cmd2);
        assertEquals(0, run2.dropped);
    }

    @Test void tokenPairedScopesHandleOutsideBufferBreakAndNestedEarlyExit() {
        Object dev = new Object(), cmd1 = new Object(), cmd2 = new Object();
        long queue = 0xAAAAL;
        var fake = new FakeDispatch();
        var run = new GpuCapture.Run(60);
        var cap = new GpuCapture(dev, null, queue, 0, 36, 83.333f, false, fake);
        GpuCapture.testExportOverride = (p, payload) -> {};
        GpuCapture.installTestOwner(cap, run);

        // 1. MappedStagingBuffer.flush opens "upload" BEFORE commandBuffer() exists, then commandBuffer() opens inside it.
        long outsideUpload = GpuCapture.openScope("upload");
        assertEquals(0L, outsideUpload);
        assertEquals(1, run.scopeNoBuffer);

        GpuCapture.beginInternal(dev, null, cmd1, 2, 0x99L, false);
        // Closing outsideUpload with 0L token must NOT increment missing or corrupt cmd1!
        GpuCapture.closeScope("upload", outsideUpload);
        assertEquals(0, run.missing);

        // 2. Nested early exit: shadow opens, inner cutout opens and exits without close, then shadow closes with its token.
        long shadowTok = GpuCapture.openScope("shadow");
        long innerCutoutTok = GpuCapture.openScope("cutout");
        assertNotEquals(0L, shadowTok);
        assertNotEquals(0L, innerCutoutTok);
        // Skip closing innerCutoutTok, close outer shadowTok directly:
        GpuCapture.closeScope("shadow", shadowTok);
        assertEquals(1, run.scopeUnclosed);

        // 3. Buffer break inside upload: open upload on cmd1, cmd1 ends, cmd2 opens with its own upload, then old token closes!
        long brokenUploadTok = GpuCapture.openScope("upload");
        GpuCapture.endInternal(dev, cmd1); // cmd1 breaks with brokenUploadTok still open (unclosed +1)
        assertEquals(2, run.scopeUnclosed);

        GpuCapture.beginInternal(dev, null, cmd2, 3, 0x99L, false);
        long cmd2UploadTok = GpuCapture.openScope("upload");
        // Stale close from brokenUploadTok must NOT pop cmd2UploadTok!
        GpuCapture.closeScope("upload", brokenUploadTok);
        assertEquals(1, run.scopeBroken);

        // cmd2UploadTok still closes cleanly!
        int missingBefore = run.missing;
        GpuCapture.closeScope("upload", cmd2UploadTok);
        assertEquals(missingBefore, run.missing);
        GpuCapture.endInternal(dev, cmd2);
    }

    @Test void streamingCsvMatchesSnapshotAndBoundedExportQueueRejectsOverflow(@TempDir Path tempDir) throws Exception {
        var r = new GpuCapture.Run(10);
        r.event("device", 0, 2, 100, -1, -1, 11, 22);
        r.event("clock", 0, 2, 101, -1, -1, 36, Float.floatToRawIntBits(83.333f));
        for (int i = 0; i < 2055; i++) {
            r.event("commands", i, 2 + i, 1000L + i, 500 + i, 900 + i, 1, 2000L + i);
        }
        Path csv1 = tempDir.resolve("streamed.csv");
        var payload = r.freezeForExport(true);
        // Mutate r after live freeze to prove snapshot isolation of primitive blocks!
        r.event("commands", 99999, 99999, 1, 1, 1, 1, 1);

        try (var w = Files.newBufferedWriter(csv1, StandardCharsets.UTF_8)) {
            payload.writeTo(w);
        }
        List<String> lines = Files.readAllLines(csv1, StandardCharsets.UTF_8);
        assertEquals(2055 + 5, lines.size()); // header + 2 meta + 2055 events + late + counters
        assertEquals("event,frame,submission,host_ns,cpu_elapsed_ns,gpu_ns,x,y", lines.getFirst());
        assertTrue(lines.get(3).startsWith("commands,0,2,"));
        assertFalse(lines.get(lines.size() - 3).startsWith("commands,99999,"), "Live export freeze must isolate blocks");

        // Test bounded export queue with a blocked slow writer + consecutive captures.
        CountDownLatch blockFirst = new CountDownLatch(1);
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch allAcceptedDone = new CountDownLatch(1 + GpuCapture.MAX_PENDING_EXPORTS);
        AtomicInteger writtenCount = new AtomicInteger();

        GpuCapture.ExportHook slowHook = (path, p) -> {
            if (writtenCount.get() == 0) {
                firstEntered.countDown();
                assertTrue(blockFirst.await(5, TimeUnit.SECONDS));
            }
            Files.writeString(path, "id=" + p.captureId, StandardCharsets.UTF_8);
            writtenCount.incrementAndGet();
            allAcceptedDone.countDown();
        };

        // Job 0 starts on worker immediately, freeing queue slots 0..MAX_PENDING_EXPORTS-1 (4 queued + 1 active = 5 total).
        assertTrue(GpuCapture.enqueueExport(new GpuCapture.Run(1), tempDir.resolve("c0.csv"), slowHook));
        assertTrue(firstEntered.await(5, TimeUnit.SECONDS));

        for (int i = 1; i <= GpuCapture.MAX_PENDING_EXPORTS; i++) {
            assertTrue(GpuCapture.enqueueExport(new GpuCapture.Run(1), tempDir.resolve("c" + i + ".csv"), slowHook));
        }
        // Queue is now at capacity (MAX_PENDING_EXPORTS = 4); next enqueue must be explicitly rejected and counted!
        assertFalse(GpuCapture.enqueueExport(new GpuCapture.Run(1), tempDir.resolve("overflow.csv"), slowHook));
        assertEquals(1L, GpuCapture.rejectedExportsCount());

        blockFirst.countDown();
        assertTrue(allAcceptedDone.await(5, TimeUnit.SECONDS));
        assertEquals(1 + GpuCapture.MAX_PENDING_EXPORTS, writtenCount.get());
        assertFalse(Files.exists(tempDir.resolve("overflow.csv")));
    }
}
