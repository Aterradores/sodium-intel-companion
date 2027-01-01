package dev.sodiumintel;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MeshBufferPolicyTest {
    @Test
    void retainsUpstreamAllocationWhenOptimizationIsDisabledOrHardwareIsIneligible() {
        assertEquals(131_072, MeshBufferPolicy.initialVertexCapacity(131_072, false));
        assertEquals(4_096, MeshBufferPolicy.initialVertexCapacity(4_096, false));
    }

    @Test
    void boundsInitialAllocationWithoutInflatingSmallerUpstreamRequests() {
        assertEquals(16_384, MeshBufferPolicy.initialVertexCapacity(131_072, true));
        assertEquals(4_096, MeshBufferPolicy.initialVertexCapacity(4_096, true));
        assertEquals(16_384, MeshBufferPolicy.initialVertexCapacity(16_384, true));
        assertEquals(4, MeshBufferPolicy.initialVertexCapacity(4, true));
    }

    @Test
    void lowersInitialNativeReservationForCompactAndExtendedVertexFormats() {
        int original = 131_072;
        int optimized = MeshBufferPolicy.initialVertexCapacity(original, true);
        assertEquals(0, optimized % 4); // Whole quad primitives.
        for (int stride : new int[]{20, 32, 48, 64, 128}) {
            long originalBytes = (long) original * stride;
            long optimizedBytes = (long) optimized * stride;
            assertEquals(originalBytes / 8, optimizedBytes);
            assertTrue(optimizedBytes <= Integer.MAX_VALUE);
        }
    }
}
