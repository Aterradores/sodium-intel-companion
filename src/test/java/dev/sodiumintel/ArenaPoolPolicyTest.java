package dev.sodiumintel;

import com.mojang.renderpearl.api.device.DeviceType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ArenaPoolPolicyTest {
    private static final long MIB = 1024L * 1024L;

    @Test
    void immediateReleaseDoesNotRetainInputAndHandlesDynamicSlotCounts() {
        long[] sizes = {1, 2, -1, 3};
        long[] stamps = {1, 2, 3, 4};
        var ready = ArenaPoolPolicy.planRelease(sizes, stamps, 4, 10);
        org.junit.jupiter.api.Assertions.assertSame(ready, ArenaPoolPolicy.planRelease(sizes, stamps, 4, 10));
        assertEquals(2, ready.targetSlot());
        assertArrayEquals(new long[]{1, 2, -1, 3}, sizes);
        assertArrayEquals(new long[]{1, 2, 3, 4}, stamps);
        long[] extended = {1, 1, 1, 1, 1, 1, 1, 1, 0};
        assertEquals(8, ArenaPoolPolicy.planRelease(extended, extended, 2, 10).targetSlot());
        assertTrue(ArenaPoolPolicy.planRelease(new long[]{0, Long.MAX_VALUE, 1}, new long[3],
                1, Long.MAX_VALUE).closeIncoming());
    }

    @Test
    void planMatchesIndependentEvictionOracle() {
        var random = new java.util.Random(142620);
        for (int sample = 0; sample < 10_000; sample++) {
            long[] sizes = new long[1 + random.nextInt(12)], stamps = new long[sizes.length];
            long total = 0;
            for (int i = 0; i < sizes.length; i++) {
                sizes[i] = random.nextInt(7) - 1;
                stamps[i] = random.nextInt(5);
                total += Math.max(0, sizes[i]);
            }
            long[] working = sizes.clone(), originalStamps = stamps.clone();
            long allowance = random.nextInt(25);
            var plan = ArenaPoolPolicy.planRelease(sizes, stamps, 2, allowance + 2);
            assertFalse(plan.closeIncoming());
            assertArrayEquals(working, sizes);
            assertArrayEquals(originalStamps, stamps);
            int count = 0;
            while (true) {
                int hole = -1, victim = -1;
                boolean duplicate = false;
                for (int i = 0; i < working.length; i++) {
                    if (working[i] <= 0) {
                        if (hole < 0) hole = i;
                        continue;
                    }
                    boolean repeated = false;
                    for (int j = 0; j < working.length; j++) {
                        if (i != j && working[j] == working[i]) repeated = true;
                    }
                    if (victim < 0 || (repeated && !duplicate)
                            || (repeated == duplicate && stamps[i] < stamps[victim])) {
                        victim = i;
                        duplicate = repeated;
                    }
                }
                if (hole >= 0 && total <= allowance) {
                    assertEquals(hole, plan.targetSlot());
                    assertEquals(count, plan.evictSlots().length);
                    break;
                }
                assertTrue(victim >= 0);
                assertEquals(victim, plan.evictSlots()[count++]);
                total -= working[victim];
                working[victim] = 0;
            }
        }
    }

    @Test
    void scopesBudgetToWindowsWddmAndSeparatesUmaFromDiscreteArc() {
        var uhd620 = IntelHardware.identify(
                "INTEL", "Intel(R) UHD Graphics 620", "Vulkan",
                "1.3.215 Intel Corporation Intel driver", "31.0.101.2141",
                DeviceType.INTEGRATED, true, 0x5917, 0, new IntelHardware.MemoryTopology(true, false));
        var arcB580Win = IntelHardware.identify(
                "INTEL", "Intel(R) Arc(TM) B580 Graphics", "Vulkan",
                "1.4.303 Intel Corporation Intel driver", "32.0.101.6734",
                DeviceType.DISCRETE, true, 0xE20B, 0, new IntelHardware.MemoryTopology(true, true));
        var mesaUhd = IntelHardware.identify(
                "INTEL", "Intel(R) UHD Graphics 620", "Vulkan",
                "1.3.289 Intel open-source Mesa driver", DeviceType.INTEGRATED, true);
        var nvidia = IntelHardware.identify(
                "NVIDIA Corporation", "GeForce RTX", "Vulkan",
                "1.4.300 NVIDIA", DeviceType.DISCRETE, true);

        assertEquals(ArenaPoolPolicy.MAX_POOL_BYTES_UMA, ArenaPoolPolicy.maxPoolBytes(uhd620));
        assertEquals(ArenaPoolPolicy.MAX_POOL_BYTES_DISCRETE, ArenaPoolPolicy.maxPoolBytes(arcB580Win));
        assertEquals(0L, ArenaPoolPolicy.maxPoolBytes(mesaUhd));
        assertEquals(0L, ArenaPoolPolicy.maxPoolBytes(nvidia));
    }

    @Test
    void storesInFirstEmptySlotWhenWithinByteBudget() {
        long[] sizes = {16 * MIB, 0L, 32 * MIB, 0L};
        long[] stamps = {1L, 0L, 2L, 0L};

        var plan = ArenaPoolPolicy.planRelease(sizes, stamps, 64 * MIB, 128 * MIB);
        assertFalse(plan.closeIncoming());
        assertEquals(1, plan.targetSlot());
        assertArrayEquals(new int[0], plan.evictSlots());
    }

    @Test
    void rejectsOversizedBufferWithoutEvictingHealthyPoolEntries() {
        long[] sizes = {16 * MIB, 32 * MIB, 64 * MIB, 0L};
        long[] stamps = {1L, 2L, 3L, 0L};

        var oversized = ArenaPoolPolicy.planRelease(sizes, stamps, 256 * MIB, 128 * MIB);
        assertTrue(oversized.closeIncoming());
        assertEquals(-1, oversized.targetSlot());
        assertArrayEquals(new int[0], oversized.evictSlots());

        var zero = ArenaPoolPolicy.planRelease(sizes, stamps, 0L, 128 * MIB);
        assertTrue(zero.closeIncoming());
    }

    @Test
    void evictsOldestDuplicateSizeBeforeUniqueWorkingSetBuffers() {
        long[] sizes = {16 * MIB, 32 * MIB, 16 * MIB, 32 * MIB};
        long[] stamps = {5L, 4L, 2L, 1L};
        // Duplicates: 16M (stamps 5, 2) and 32M (stamps 4, 1); oldest duplicate is slot 3 (stamp 1).

        var plan = ArenaPoolPolicy.planRelease(sizes, stamps, 32 * MIB, 128 * MIB);
        assertFalse(plan.closeIncoming());
        assertArrayEquals(new int[]{3}, plan.evictSlots());
        assertEquals(3, plan.targetSlot());
    }

    @Test
    void evictsMultipleOldestEntriesDeterministicallyToHonorHardByteBudget() {
        long[] sizes = {16 * MIB, 32 * MIB, 32 * MIB, 16 * MIB};
        long[] stamps = {1L, 2L, 4L, 3L}; // total = 96 MiB; adding 96 MiB under 128 MiB requires <= 32 MiB left

        var plan = ArenaPoolPolicy.planRelease(sizes, stamps, 96 * MIB, 128 * MIB);
        assertFalse(plan.closeIncoming());
        // Oldest duplicate is slot 0 (16M, stamp 1 -> 80M left), next duplicate is slot 1 (32M, stamp 2 -> 48M left),
        // next oldest unique is slot 3 (16M, stamp 3 -> 32M left). 32M + 96M = 128M <= 128M!
        assertArrayEquals(new int[]{0, 1, 3}, plan.evictSlots());
        assertEquals(0, plan.targetSlot());
    }
}
