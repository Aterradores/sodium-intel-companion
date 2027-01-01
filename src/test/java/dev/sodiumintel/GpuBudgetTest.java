package dev.sodiumintel;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GpuBudgetTest {
    @Test
    void followsDisplayAndRejectsUnknownOrImplausibleModes() {
        assertEquals(8_333_333, GpuBudget.period(60));
        assertEquals(3_472_222, GpuBudget.period(144));
        assertEquals(8_341_675, GpuBudget.period(59.94f), 1);
        for (float hz : new float[]{0, -1, 12, 4000, Float.NaN, Float.POSITIVE_INFINITY}) {
            assertEquals(0, GpuBudget.period(hz));
        }
    }

    @Test
    void countsOnlyUnspentTimeAndNeverCatchesUp() {
        long period = GpuBudget.period(60);
        assertEquals(0, GpuBudget.remaining(period, 0, 9000));
        assertEquals(0, GpuBudget.remaining(period, 1000, 900));
        assertEquals(0, GpuBudget.remaining(period, 1000, period - 900));
        assertEquals(0, GpuBudget.remaining(period, 1000, 31_000_000));
        assertEquals(0, GpuBudget.remaining(0, 1000, 1_000_000));
        assertEquals(period - 4_000_000, GpuBudget.remaining(period, 1_000_000, 5_000_000));
    }
}
