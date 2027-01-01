package dev.sodiumintel;

public final class TerrainPolicy {
    private TerrainPolicy() {
    }

    public static int automaticWorkerCount(int sodiumCount, int logicalProcessors, boolean integratedIntel) {
        if (!integratedIntel || logicalProcessors <= 8) {
            return sodiumCount;
        }
        return Math.min(sodiumCount, logicalProcessors / 3);
    }
}
