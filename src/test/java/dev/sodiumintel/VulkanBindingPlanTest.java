package dev.sodiumintel;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class VulkanBindingPlanTest {
    @Test
    void deduplicationKeepsFirstBindingInOrder() {
        List<String> items = List.of("slotA:first", "slotB:only", "slotA:duplicate", "slotC:last");
        Map<String, String> dedup = VulkanBindingPlanPolicy.deduplicateFirstWins(items, s -> s.split(":")[0]);
        assertEquals(List.of("slotA", "slotB", "slotC"), List.copyOf(dedup.keySet()));
        assertEquals("slotA:first", dedup.get("slotA"));
        assertEquals("slotB:only", dedup.get("slotB"));
        assertEquals("slotC:last", dedup.get("slotC"));
    }

    @Test
    void heapSelectionExcludesDrawSlotsAndPreservesOrder() {
        Map<String, String> dedup = VulkanBindingPlanPolicy.deduplicateFirstWins(
                List.of("h0:a", "d0:b", "h1:c", "d1:d"), s -> s.split(":")[0]);
        var heap = VulkanBindingPlanPolicy.selectHeapEntries(dedup, k -> k.startsWith("d"));
        assertEquals(2, heap.size());
        assertEquals("h0", heap.get(0).getKey());
        assertEquals("h1", heap.get(1).getKey());
    }

    @Test
    void arrayElementsResetWhenDescriptorTypeChanges() {
        int[] elems = VulkanBindingPlanPolicy.computeArrayElements(
                List.of("SAMPLER_2D", "SAMPLER_2D", "SAMPLER_2D", "TEXEL_BUF", "TEXEL_BUF", "SAMPLER_2D"));
        assertArrayEquals(new int[]{0, 1, 2, 0, 1, 0}, elems);
    }
}
