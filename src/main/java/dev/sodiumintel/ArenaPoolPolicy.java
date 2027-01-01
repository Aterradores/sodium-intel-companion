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
    private static final ReleasePlan REJECTED = new ReleasePlan(-1, NO_EVICTIONS, true);
    private static final ReleasePlan[] EMPTY_SLOT = new ReleasePlan[8];
    static {
        // A zero-length array exposes no mutable elements. Never share plans with actual evictions.
        for (int i = 0; i < EMPTY_SLOT.length; i++) EMPTY_SLOT[i] = new ReleasePlan(i, NO_EVICTIONS, false);
    }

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
            return REJECTED;
        }
        if (maxPoolBytes <= 0L || incomingSize <= 0L || incomingSize > maxPoolBytes) {
            return REJECTED;
        }

        int capacity = slotSizes.length;
        long totalBytes = 0L;
        int targetSlot = -1;
        for (int i = 0; i < capacity; i++) {
            long size = slotSizes[i];
            if (size > 0L) {
                // A malformed snapshot must not wrap the total and admit another buffer.
                if (size > Long.MAX_VALUE - totalBytes) return REJECTED;
                totalBytes += size;
            } else if (targetSlot < 0) {
                targetSlot = i;
            }
        }
        if (targetSlot >= 0 && totalBytes <= maxPoolBytes - incomingSize) {
            return targetSlot < EMPTY_SLOT.length ? EMPTY_SLOT[targetSlot]
                    : new ReleasePlan(targetSlot, NO_EVICTIONS, false);
        }

        // Only the size snapshot changes. A non-positive slot never participates in stamp comparisons.
        long[] sizes = Arrays.copyOf(slotSizes, capacity);
        int[] evicted = new int[capacity];
        int evictedCount = 0;

        do {
            int victim = chooseVictim(sizes, slotStamps);
            if (victim < 0) return REJECTED;
            evicted[evictedCount++] = victim;
            totalBytes -= sizes[victim];
            sizes[victim] = 0L;
            if (targetSlot < 0 || victim < targetSlot) targetSlot = victim;
        } while (totalBytes > maxPoolBytes - incomingSize);
        return new ReleasePlan(targetSlot, evictedCount == capacity ? evicted : Arrays.copyOf(evicted, evictedCount), false);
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
