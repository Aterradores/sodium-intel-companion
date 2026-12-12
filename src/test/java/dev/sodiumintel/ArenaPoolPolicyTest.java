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
