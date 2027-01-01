package dev.sodiumintel;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.util.Random;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MixedInputPacingTest {
    private static long sample(MixedInputPacing p) {
        return p.next(true, 26_000_000, 10_000_000, 0, 100_000);
    }

    @Test void threeRecentWaitsAndBoundedRise() {
        var p = new MixedInputPacing(false);
        assertEquals(0, sample(p));
        assertEquals(0, sample(p));
        assertEquals(900_000, sample(p));
        assertEquals(1_900_000, p.next(true,26_000_000,9_100_000,900_000,100_000));
        assertEquals(2_900_000, sample(p));
        assertEquals(3_900_000, sample(p));
        assertEquals(4_900_000, sample(p));
        assertEquals(4_900_000, sample(p));
        // A single reduced wait lowers the following three predictions.
        assertEquals(900_000, p.next(true,23_000_000,4_000_000,0,100_000));
        assertEquals(900_000, sample(p));
        assertEquals(900_000, sample(p));
        assertEquals(1_900_000, sample(p));
    }

    @Test void stopImmediatelyOnPressureAndInvalidOrAmbiguousSamples() {
        var p = new MixedInputPacing(false);
        for (long[] v : new long[][] {
                {0,26,10,0,0}, {1,26,1,0,0}, {1,31,10,0,0}, {1,26,10,0,3},
                {1,26,10,0,-1}, {1,26,10,-1,0}, {1,45,30,0,0}, {1,11,10,0,0},
                {1,32,10,23,0}, {1,26,27,0,0}, {1,30,0,15,0}}) {
            for (int i = 0; i < 6; ++i) sample(p);
            assertTrue(sample(p) > 0);
            assertEquals(0, p.next(v[0]!=0,v[1]*1_000_000,v[2]*1_000_000,v[3]*1_000_000,v[4]*1_000_000));
            assertEquals(0, sample(p));
            assertEquals(0, sample(p));
        }
        p.reset();
        assertEquals(0, sample(p));
    }

    @Test void boundedAtVariableLoadAndAfterLongFrames() {
        var rand = new Random(8250);
        var p = new MixedInputPacing(false);
        long pause = 0;
        int predicted = 0;
        for (int i = 0; i < 100_000; i++) {
            long frame = rand.nextLong(14_000_000, 38_000_000);
            long wait = Math.max(0,frame-pause-rand.nextLong(8_000_000,22_000_000));
            long result = p.next(true,frame,wait,pause,80_000);
            assertTrue(result>=0 && result<=Math.min(frame/4, MixedInputPacing.LIMIT));
            if (result!=0) {
                assertTrue(result + 2_500_000 <= wait + pause);
                assertTrue(wait>=1_500_000);
                predicted++;
            }
            pause = result;
        }
        assertTrue(predicted>0);
    }

    @Test void responsiveRiseNeedsThreeStrongSamplesAndYieldsUnderLoad() {
        var p = new MixedInputPacing(true);
        assertEquals(0, sample(p));
        assertEquals(0, sample(p));
        assertEquals(1_900_000, sample(p));
        assertEquals(3_900_000, sample(p));
        assertEquals(4_900_000, sample(p));
        assertEquals(4_900_000, p.next(true, 28_000_000, 13_000_000, 0, 100_000));
        assertEquals(4_900_000, p.next(true, 28_000_000, 13_000_000, 0, 100_000));
        assertEquals(6_400_000, p.next(true, 28_000_000, 13_000_000, 0, 100_000));
        assertEquals(1_900_000, p.next(true, 31_000_000, 10_000_000, 0, 100_000));
        assertEquals(0, p.next(true, 31_000_000, 2_000_000, 6_000_000, 100_000));
        assertEquals(0, sample(p));
        assertEquals(0, sample(p));
        assertEquals(0, p.next(false, 27_000_000, 12_000_000, 0, 100_000));
    }

    @Test void responsiveModeKeepsReserveAcrossChangingLoads() {
        var p = new MixedInputPacing(true);
        var rand = new Random(2027);
        long park = 0;
        for (int i = 0; i < 100_000; i++) {
            long frame = rand.nextLong(10_000_000, 50_000_000);
            long wait = Math.max(0, frame - park - rand.nextLong(5_000_000, 32_000_000));
            long result = p.next(true, frame, wait, park, 100_000);
            assertTrue(result >= 0 && result <= Math.min(frame / 4, 6_500_000L));
            if (result > 0) assertTrue(result + 2_500_000 <= wait + park);
            if (frame - wait - park > 20_000_000L) assertTrue(result <= 2_000_000L);
            if (frame - wait - park > 25_000_000L || frame > 36_000_000L) assertEquals(0, result);
            park = result;
        }
    }

    private static long run(MixedInputPacing p) {
        long sum = 0;
        for (int i=0; i<100_000; i++) sum += sample(p);
        return sum;
    }

    @Test void noPerFrameAllocation() {
        ThreadMXBean bean = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        if (!bean.isThreadAllocatedMemoryEnabled()) bean.setThreadAllocatedMemoryEnabled(true);
        var p = new MixedInputPacing(false);
        for (int i=0; i<6; i++) assertTrue(run(p)>0);
        bean.getCurrentThreadAllocatedBytes();
        long before=bean.getCurrentThreadAllocatedBytes();
        long result=run(p);
        long after=bean.getCurrentThreadAllocatedBytes();
        assertTrue(before>=0);
        assertEquals(490_000_000_000L,result);
        assertEquals(0,after-before);
    }
}
