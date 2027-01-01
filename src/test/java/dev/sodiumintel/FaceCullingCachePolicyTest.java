package dev.sodiumintel;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

class FaceCullingCachePolicyTest {
    @Test
    void detectsMarginCrossingsInsideTheSameSectionInBothDirections() {
        assertNotEquals(FaceCullingCachePolicy.axisKey(0, -8, 8), FaceCullingCachePolicy.axisKey(3, -8, 8));
        assertNotEquals(FaceCullingCachePolicy.axisKey(3, -8, 8), FaceCullingCachePolicy.axisKey(0, -8, 8));
        assertNotEquals(key(13), key(14));
        assertNotEquals(key(14), key(13));
        // Region zero does not contain section -1: its NEG margin does not change here.
        assertEquals(key(0), key(3));
        assertEquals(key(0), key(2));
        assertEquals(key(3), key(13));
        assertEquals(key(14), key(18));
    }

    @Test
    void retainsTheSameThresholdsAtNegativeCoordinates() {
        assertEquals(key(0), FaceCullingCachePolicy.axisKey(-128, -8, 8));
        assertNotEquals(FaceCullingCachePolicy.axisKey(-16, -8, 8), FaceCullingCachePolicy.axisKey(-13, -8, 8));
        assertNotEquals(FaceCullingCachePolicy.axisKey(-19, -8, 8), FaceCullingCachePolicy.axisKey(-18, -8, 8));
    }

    @Test
    void movementFarOutsideARegionDoesNotInvalidateItsBatches() {
        assertEquals(key(-1_000_000), key(-2_000_000));
        assertEquals(key(1_000_000), key(2_000_000));
        assertEquals(key(Integer.MIN_VALUE), key(-2_000_000));
        assertEquals(key(Integer.MAX_VALUE), key(2_000_000));
    }

    @Test
    void keysAreEqualIfAndOnlyIfEverySectionHasTheSameActualFaceMask() {
        for (int regionChunk : new int[]{-8, 0}) {
            long[] keys = new long[193];
            int[] masks = new int[193];
            for (int index = 0; index < keys.length; index++) {
                int camera = regionChunk * 16 - 32 + index;
                keys[index] = FaceCullingCachePolicy.axisKey(camera, regionChunk, 8);
                for (int section = 0; section < 8; section++) {
                    long min = (long) (regionChunk + section) * 16;
                    if (camera > min - 3) masks[index] |= 1 << (section * 2);
                    if (camera < min + 19) masks[index] |= 2 << (section * 2);
                }
            }
            for (int first = 0; first < keys.length; first++) {
                for (int second = first; second < keys.length; second++) {
                    assertEquals(masks[first] == masks[second], keys[first] == keys[second]);
                }
            }
        }
    }

    private static long key(int block) {
        return FaceCullingCachePolicy.axisKey(block, 0, 8);
    }
}
