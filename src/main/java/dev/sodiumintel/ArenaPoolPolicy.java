package dev.sodiumintel;

import java.util.Arrays;

/**
 * Deterministic, byte-bounded reuse policy for Sodium's {@code ArenaAggregator.releaseBufferForReuse}
 * on Intel Windows WDDM drivers, replacing upstream's random slot eviction ({@code Math.random() * 8}).
 */
public final class ArenaPoolPolicy {
    public static final long MAX_POOL_BYTES_UMA = 128L * 1024L * 1024L;
    public static final long MAX_POOL_BYTES_DISCRETE = 256L * 1024L * 1024L;
    private static final int[] NO_EVICTIONS = new int[0];

    private ArenaPoolPolicy() {
    }

    public static long maxPoolBytes(IntelHardware.Profile profile) {
        if (profile == null || !profile.isWindowsWddm()) {
            return 0L;
        }
        return profile.isDiscreteArc() ? MAX_POOL_BYTES_DISCRETE : MAX_POOL_BYTES_UMA;
    }

    /**
     * Plans a deterministic release into a fixed-slot buffer pool under a hard total-byte budget.
     *
     * <p>Invariants guaranteed by the returned plan:
     * <ul>
     *     <li>If {@code incomingSize <= 0} or {@code incomingSize > maxPoolBytes}, the incoming buffer
     *     is closed directly without disturbing existing pooled buffers.</li>
     *     <li>Otherwise, zero or more existing slots are evicted deterministically (oldest duplicate size
     *     first, then oldest overall slot) until a free slot exists and
     *     {@code remainingPoolBytes + incomingSize <= maxPoolBytes}.</li>
     * </ul>
     */
    public static ReleasePlan planRelease(long[] slotSizes, long[] slotStamps, long incomingSize, long maxPoolBytes) {
        if (slotSizes == null || slotStamps == null || slotSizes.length == 0 || slotSizes.length != slotStamps.length) {
            return new ReleasePlan(-1, NO_EVICTIONS, true);
        }
        if (maxPoolBytes <= 0L || incomingSize <= 0L || incomingSize > maxPoolBytes) {
            return new ReleasePlan(-1, NO_EVICTIONS, true);
        }

        int capacity = slotSizes.length;
        long[] sizes = Arrays.copyOf(slotSizes, capacity);
        long[] stamps = Arrays.copyOf(slotStamps, capacity);
        long totalBytes = 0L;
        for (int i = 0; i < capacity; i++) {
            if (sizes[i] > 0L) {
                // A malformed snapshot must not wrap the total and admit another buffer.
                if (sizes[i] > Long.MAX_VALUE - totalBytes) return new ReleasePlan(-1, NO_EVICTIONS, true);
                totalBytes += sizes[i];
            } else {
                sizes[i] = 0L;
                stamps[i] = 0L;
            }
        }

        int[] evicted = new int[capacity];
        int evictedCount = 0;

        int targetSlot;
        while ((targetSlot = findFirstEmpty(sizes)) < 0 || totalBytes > maxPoolBytes - incomingSize) {
            int victim = chooseVictim(sizes, stamps);
            if (victim < 0) {
                return new ReleasePlan(-1, NO_EVICTIONS, true);
            }
            evicted[evictedCount++] = victim;
            totalBytes -= sizes[victim];
            sizes[victim] = 0L;
            stamps[victim] = 0L;
        }

        return new ReleasePlan(targetSlot, evictedCount == 0 ? NO_EVICTIONS : Arrays.copyOf(evicted, evictedCount), false);
    }

    private static int findFirstEmpty(long[] sizes) {
        for (int i = 0; i < sizes.length; i++) {
            if (sizes[i] <= 0L) return i;
        }
        return -1;
    }

    private static int chooseVictim(long[] sizes, long[] stamps) {
        int duplicateVictim = -1;
        long duplicateOldestStamp = Long.MAX_VALUE;
        int oldestVictim = -1;
        long oldestStamp = Long.MAX_VALUE;

        for (int i = 0; i < sizes.length; i++) {
            long size = sizes[i];
            if (size <= 0L) continue;
            long stamp = stamps[i];

            if (oldestVictim < 0 || stamp < oldestStamp) {
                oldestVictim = i;
                oldestStamp = stamp;
            }

            if ((duplicateVictim < 0 || stamp < duplicateOldestStamp) && hasDuplicate(sizes, size)) {
                duplicateVictim = i;
                duplicateOldestStamp = stamp;
            }
        }
        return duplicateVictim >= 0 ? duplicateVictim : oldestVictim;
    }

    private static boolean hasDuplicate(long[] sizes, long target) {
        int count = 0;
        for (long size : sizes) {
            if (size == target && ++count == 2) return true;
        }
        return false;
    }

    public record ReleasePlan(int targetSlot, int[] evictSlots, boolean closeIncoming) {
    }
}
