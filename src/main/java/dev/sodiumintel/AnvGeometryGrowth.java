package dev.sodiumintel;

import java.lang.management.ManagementFactory;

/** Size the first shared geometry arena once on a high-memory UMA machine. */
public final class AnvGeometryGrowth {
    static final long MIB = 1L << 20;
    private AnvGeometryGrowth() {}

    public static long choose(long offered, long required, int count, int distance, long total, long free) {
        // Only the empty bootstrap arena of Sodium 0.9.4. No rounding of a
        // request, no cap on later growth, no changes for other distances.
        if (count != 1 || required != 0 || offered != 32 * MIB || distance != 12
                || total < 16L * 1024 * MIB || free < 2L * 1024 * MIB) return offered;
        return 320 * MIB;
    }

    public static long initial(long offered, long required, int count, int distance) {
        if (count != 1 || required != 0 || distance != 12) return offered;
        try {
            if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
                return choose(offered, required, count, distance, os.getTotalMemorySize(), os.getFreeMemorySize());
            }
        } catch (SecurityException unavailable) {
            // The game's policy is the safe fallback.
        }
        return offered;
    }
}
