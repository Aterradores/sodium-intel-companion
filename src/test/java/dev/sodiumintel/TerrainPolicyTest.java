package dev.sodiumintel;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TerrainPolicyTest {
    @Test
    void retainsExistingWorkerCountsForOlderIntelAndDiscreteGpus() {
        assertEquals(2, TerrainPolicy.automaticWorkerCount(2, 8, true));
        assertEquals(10, TerrainPolicy.automaticWorkerCount(10, 16, false));
        assertEquals(5, TerrainPolicy.automaticWorkerCount(10, 16, true));
        assertEquals(2, TerrainPolicy.automaticWorkerCount(2, 16, true));
    }
}
