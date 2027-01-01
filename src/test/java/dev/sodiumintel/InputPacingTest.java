package dev.sodiumintel;

import org.junit.jupiter.api.Test;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class InputPacingTest {
    private static long stable(InputPacing p, long frame, long slack) {
        p.reset();
        long pause = 0;
        for (int i = 0; i < 64; i++) {
            pause = p.next(frame, slack - pause, pause, 150_000);
            if (i < 6) assertEquals(0, pause);
            assertTrue(pause < slack);
        }
        return pause;
    }

    private static void assertSettlesAt(long frame, long slack, long expected) {
        long actual = stable(new InputPacing(), frame, slack);
        // Integer division by four can leave the budget up to three ns short.
        assertTrue(actual <= expected && actual >= expected - 3, () -> "Expected " + expected + ", got " + actual);
    }

    @Test
    void waitsForSustainedGpuPressureAndKeepsTimeForTicks() {
        var p = new InputPacing();
        long pause = stable(p, 32_000_000, 26_000_000);
        assertTrue(pause > 19_000_000 && pause <= InputPacing.MAX_PARK);
        assertEquals(0, p.next(32_000_000, 300_000, pause, 100_000));
        assertEquals(0, p.next(32_000_000, 26_000_000, 0, 100_000));
        assertTrue(stable(p, 14_000_000, 9_000_000) > 4_500_000);
        p.reset();
        assertEquals(0, stable(p, 3_500_000, 2_500_000));
        assertEquals(0, stable(p, 12_000_000, 500_000));
    }

    @Test
    void extraDelayRequiresBothFrameAndWaitHeadroom() {
        // Expected pauses include the 150 us already spent after the Vulkan wait.
        assertSettlesAt(14_000_000, 9_000_000, 6_050_000);
        assertSettlesAt(24_000_000, 22_000_000, 14_850_000);
        assertSettlesAt(32_000_000, 19_000_000, 14_050_000);
        assertSettlesAt(28_000_000, 25_000_000, 18_350_000);
        assertSettlesAt(32_000_000, 26_000_000, 21_400_000);
        assertSettlesAt(40_000_000, 33_000_000, 22_850_000);
    }

    @Test
    void extraDelayDropsImmediatelyAndRecoversGradually() {
        var p = new InputPacing();
        stable(p, 40_000_000, 33_000_000);
        long pause = p.next(32_000_000, 19_000_000, 0, 150_000);
        assertEquals(14_050_000, pause);
        for (int i = 0; i < 5; i++) {
            assertEquals(pause, p.next(40_000_000, 33_000_000 - pause, pause, 150_000));
        }
        assertEquals(16_250_000, p.next(40_000_000, 33_000_000 - pause, pause, 150_000));
    }

    @Test
    void staleSamplesOversleepAndLongPausesClearTheEstimate() {
        for (long[] invalid : new long[][]{
                {100_000_000L, 25_000_000, 0, 10}, {12_000_000, 4_000_000, 0, 5_000_000},
                {44_000_000, 18_000_000, InputPacing.MAX_PARK + 1_000_001, 10}, {10_000_000, 30_000_000, 0, 10},
                {14_000_000, 11_000_000, 4_000_000, 0}, {16_000_000, 8_000_000, -1, 0},
                {12_000_000, 5_000_000, 0, -1}, {Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE, 0}}) {
            var p = new InputPacing();
            assertTrue(stable(p, 32_000_000, 26_000_000) > 0);
            assertEquals(0, p.next(invalid[0], invalid[1], invalid[2], invalid[3]));
            assertEquals(0, p.next(32_000_000, 26_000_000, 0, 100_000));
        }
    }

    @Test
    void neverPredictFromAnEasyFrameAlone() {
        var p = new InputPacing();
        stable(p, 32_000_000, 26_000_000);
        long low = p.next(32_000_000, 5_000_000, 0, 100_000);
        assertEquals(2_900_000L, low);
        for (int i = 0; i < 5; i++) assertEquals(low, p.next(32_000_000, 26_000_000, 0, 100_000));
        assertTrue(p.next(32_000_000, 26_000_000, 0, 100_000) > low);
        p.reset();
        assertEquals(0, stable(p, 5_999_999, 4_000_000));
    }

    @Test
    void backsOffUnderPersistentCpuPressureEvenWhenVulkanStillWaits() {
        var p = new InputPacing();
        assertEquals(0, stable(p, 41_000_000, 13_000_000));
        assertTrue(stable(p, 41_000_000, 27_000_000) > 0);
        // A single expensive tick lowers the budget. Two successive heavy frames clear it.
        long first = p.next(41_000_000, 13_000_000, 0, 100_000);
        assertTrue(first > 0 && first < 13_000_000);
        assertEquals(0, p.next(41_000_000, 13_000_000 - first, first, 100_000));
        for (int i=0; i<6; ++i) assertEquals(0, p.next(32_000_000, 26_000_000, 0, 100_000));
        assertTrue(p.next(32_000_000, 26_000_000, 0, 100_000) > 0);
        // Faster scenes should not oscillate around the 50% mark on a short frame.
        assertTrue(stable(p, 13_000_000, 5_500_000) > 0);
    }

    @Test
    void suddenLoadChangesAlwaysReserveHeadroom() {
        var p = new InputPacing();
        var random = new Random(620);
        long pause = 0;
        for (int i = 0; i < 100_000; i++) {
            long cost = random.nextLong(1_000_000, 35_000_000);
            long gpu = random.nextLong(18_000_000, 63_000_000);
            long wait = Math.max(0, gpu - cost - pause);
            long frame = cost + pause + wait;
            long next = p.next(frame, wait, pause, 90_000);
            assertTrue(next >= 0 && next <= Math.min(frame * 11 / 16, InputPacing.MAX_PARK));
            assertTrue(next <= (wait + pause) * 17 / 20);
            if (wait == 0) assertEquals(0, next);
            pause = next;
        }
    }
}
