package dev.sodiumintel;

import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ChunkIndexMathTest {
    @Test
    void nativeSentinelAndFullRangeOfRealisticDiameters() {
        for (int d : new int[]{Integer.MIN_VALUE, -1, 0, 1}) assertEquals(0, ChunkIndexMath.multiplier(d));
        for (int diameter = 2; diameter <= 257; diameter++) {
            long factor = ChunkIndexMath.multiplier(diameter);
            assertTrue(factor > 0);
            for (int n = -4096; n <= 4096; n++) compare(n, diameter, factor);
            for (int n = 0; n <= diameter + 1; n++) {
                compare(Integer.MIN_VALUE + n, diameter, factor);
                compare(Integer.MAX_VALUE - n, diameter, factor);
            }
        }
    }

    @Test
    void unsignedReciprocalIsExactForAllSignsAndLargestIntegers() {
        Random random = new Random(943);
        for (int d : new int[]{2, 3, 7, 8, 9, 21, 23, 31, 32, 33, 71, 46340, 65535, 65536, 1 << 30, Integer.MAX_VALUE}) {
            long f = ChunkIndexMath.multiplier(d);
            for (int x : new int[]{0, 1, -1, -d, d, -d-1, d+1, Integer.MIN_VALUE, Integer.MAX_VALUE}) compare(x, d, f);
        }
        for (int i = 0; i < 500_000; i++) {
            int d = random.nextInt(2, Integer.MAX_VALUE);
            long f = ChunkIndexMath.multiplier(d);
            compare(random.nextInt(), d, f);
            compare(-d, d, f);
            compare(d-1, d, f);
            compare(Integer.MIN_VALUE, d, f);
        }
    }

    private static void compare(int x, int d, long multiplier) {
        int expected = Math.floorMod(x, d);
        int result = ChunkIndexMath.wrap(x, d, multiplier);
        if (result != expected) fail(x + " mod " + d + " expected " + expected + " got " + result);
    }
}
