package dev.sodiumintel;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MeshTimeBufferPolicyTest {
    @Test
    void includesTheFirstAndLastSectionOfRegionZero() {
        long capacity = MeshTimeBufferPolicy.correctedCapacity(0, 0);
        assertEquals(1_024, capacity);
        assertTrue(255L * Integer.BYTES + Integer.BYTES <= capacity);
    }

    @Test
    void preservesAnAlreadySufficientDoublingProposal() {
        assertEquals(65_536, MeshTimeBufferPolicy.correctedCapacity(65_536, 63));
        assertEquals(131_072, MeshTimeBufferPolicy.correctedCapacity(131_072, 64));
    }

    @Test
    void coversARegionWhoseIdJumpsPastTheDoublingProposal() {
        int index = 1_000;
        long incompleteUpstreamCapacity = (long) index * 1_024;
        long capacity = MeshTimeBufferPolicy.correctedCapacity(incompleteUpstreamCapacity, index);
        long lastWriteOffset = ((long) index * 256 + 255) * Integer.BYTES;
        assertEquals(1_025_024, capacity);
        assertEquals(capacity, lastWriteOffset + Integer.BYTES);
    }

    @Test
    void performsIndexAdditionAndMultiplicationWithoutIntegerOverflow() {
        long capacity = MeshTimeBufferPolicy.correctedCapacity(0, Integer.MAX_VALUE);
        assertEquals(2_199_023_255_552L, capacity);
        assertTrue(capacity > Integer.MAX_VALUE);
    }

    @Test
    void rejectsInvalidSizesBeforeReturningAnUnsafeCapacity() {
        assertThrows(IllegalArgumentException.class, () -> MeshTimeBufferPolicy.correctedCapacity(-1, 0));
        assertThrows(IllegalArgumentException.class, () -> MeshTimeBufferPolicy.correctedCapacity(1_024, -1));
    }
}
