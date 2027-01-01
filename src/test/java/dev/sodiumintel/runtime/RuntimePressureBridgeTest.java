package dev.sodiumintel.runtime;

import com.sun.management.ThreadMXBean;
import dev.javaruntime.api.RuntimePressureSnapshot;
import java.lang.management.ManagementFactory;
import org.junit.jupiter.api.Test;
import static dev.javaruntime.api.RuntimePressureSnapshot.*;
import static org.junit.jupiter.api.Assertions.*;

class RuntimePressureBridgeTest {
    private final FrameBudget budget = new FrameBudget();
    private final RuntimePressureBridge bridge = new RuntimePressureBridge(budget);
    private final RuntimePressureSnapshot.Publisher mock = new RuntimePressureSnapshot.Publisher();
    private static final long LAST = 100, DUE = LAST + 2_000_000_000L;

    @Test
    void absentAndNominalRespectTheOriginalRefreshDeadline() {
        budget.beginFrame();
        assertTrue(budget.refreshDue(1, 0));
        assertFalse(budget.refreshDue(DUE - 1, LAST));
        assertTrue(budget.refreshDue(DUE, LAST));
        bridge.onRuntimeReady(mock.snapshot());
        assertEquals(0, bridge.sample(1)); // No GC has been published.
        budget.beginFrame();
        assertTrue(budget.refreshDue(DUE, LAST));
    }

    @Test
    void readsTheLiveViewAndCannotStarveMaintenance() {
        bridge.onRuntimeReady(mock.snapshot());
        for (int state : new int[]{ELEVATED, CRITICAL}) {
            mock.metrics(87, 0, 0, state, JIT_CODE_CACHE);
            budget.beginFrame();
            assertTrue(budget.refreshDue(1, 0));
            assertFalse(budget.refreshDue(DUE - 1, LAST));
            assertFalse(budget.refreshDue(DUE, LAST));
            budget.beginFrame();
            assertTrue(budget.refreshDue(DUE + 1, LAST));
        }
        mock.metrics(0, 0, 0, NOMINAL, 0);
        budget.beginFrame();
        assertTrue(budget.refreshDue(DUE, LAST));
    }

    @Test
    void samplesOnceAtTheBoundaryEvenWhenThePressureChangesMidFrame() {
        int[] calls = {0};
        budget.attach(now -> ++calls[0] == 1 ? FrameBudget.ELEVATED : 0);
        budget.beginFrame();
        assertFalse(budget.refreshDue(DUE - 1, LAST));
        assertFalse(budget.refreshDue(DUE, LAST));
        assertEquals(1, calls[0]);
        budget.beginFrame();
        assertTrue(budget.refreshDue(DUE + 1, LAST));
        assertEquals(2, calls[0]);
    }

    @Test
    void gcEndUsesHalfOpenWindowAndMonotonicSubtractionAcrossWraparound() {
        bridge.onRuntimeReady(mock.snapshot());
        long end = Long.MAX_VALUE - 10;
        mock.gc(123, end);
        assertEquals(0, bridge.sample(end - 1));
        assertEquals(FrameBudget.RECENT_GC, bridge.sample(end));
        assertEquals(FrameBudget.RECENT_GC, bridge.sample(end + 15_999_999L));
        assertEquals(0, bridge.sample(end + 16_000_000L));
        mock.metrics(0, 0, 0, CRITICAL, GC);
        assertEquals(FrameBudget.CRITICAL | FrameBudget.RECENT_GC, bridge.sample(end + 1));
        mock.metrics(0, 0, 0, NOMINAL, 0);
        budget.attach(now -> bridge.sample(end + 1));
        budget.beginFrame();
        assertFalse(budget.refreshDue(DUE, LAST));
        budget.beginFrame();
        assertTrue(budget.refreshDue(DUE + 1, LAST));
    }

    @Test
    void mixedPredictionRequiresProviderAndRespectsFreshGcAndCriticalState() {
        budget.beginFrame();
        assertFalse(budget.allowsMixedPacing());
        bridge.onRuntimeReady(mock.snapshot());
        budget.beginFrame();
        assertTrue(budget.allowsMixedPacing());
        mock.metrics(0, 0, 0, CRITICAL, CPU_SAT);
        assertTrue(budget.allowsMixedPacing()); // no mid-frame resampling
        budget.beginFrame();
        assertFalse(budget.allowsMixedPacing());
        mock.metrics(0, 0, 0, ELEVATED, IO_WAIT);
        budget.beginFrame();
        assertTrue(budget.allowsMixedPacing());
        mock.gc(10, 100);
        budget.attach(now -> bridge.sample(101));
        budget.beginFrame();
        assertFalse(budget.allowsMixedPacing());
    }

    private int exercise(int frames) {
        int probes = 0;
        for (int i = 0; i < frames; i++) {
            budget.beginFrame();
            if (budget.refreshDue(DUE + i, LAST)) probes++;
        }
        return probes;
    }

    @Test
    void repeatedSamplingAndDeferralAllocateNoBytesOnTheCallingThread() {
        var bean = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        assertTrue(bean.isThreadAllocatedMemorySupported());
        if (!bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);
        bridge.onRuntimeReady(mock.snapshot());
        mock.gc(42, System.nanoTime());
        mock.metrics(95, 0, 0, CRITICAL, GC);
        bean.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < 6; i++) assertEquals(50_000, exercise(100_000));
        long before = bean.getCurrentThreadAllocatedBytes();
        int probes = exercise(100_000);
        long after = bean.getCurrentThreadAllocatedBytes();
        assertTrue(before >= 0);
        assertEquals(50_000, probes);
        assertEquals(0, after - before);
    }
}
