package dev.sodiumintel;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class VulkanBindingPlanPolicyTest {
    @Test
    void descriptorShadowTableTracksFlushedImagesAndSamplersAndFailsClosedOnNonStandardLayout() {
        var shadow = new VulkanBindingPlanPolicy.DescriptorShadowTable();
        assertFalse(shadow.matchesFlushedImage(0, 100L));
        assertFalse(shadow.matchesFlushedSampler(0, 200L));

        // Standard image flush (binding=1, type=2, layout=1, buffer=false)
        shadow.recordFlushed(1, 5, 2, 0xABCDEFL, 0L, 1, false);
        assertTrue(shadow.matchesFlushedImage(5, 0xABCDEFL));
        assertFalse(shadow.matchesFlushedImage(5, 0x12345L));
        assertFalse(shadow.matchesFlushedImage(5, 0L));

        // Growth beyond initial 64 capacity
        shadow.recordFlushed(1, 130, 2, 0x7777L, 0L, 1, false);
        assertTrue(shadow.matchesFlushedImage(130, 0x7777L));

        // Non-standard layout invalidates fast match (fail-closed sentinel 0L)
        shadow.recordFlushed(1, 5, 2, 0xABCDEFL, 0L, 5, false);
        assertFalse(shadow.matchesFlushedImage(5, 0xABCDEFL));

        // Standard sampler flush (binding=0, type=0, view=0, layout=0, buffer=false)
        shadow.recordFlushed(0, 3, 0, 0L, 0x9999L, 0, false);
        assertTrue(shadow.matchesFlushedSampler(3, 0x9999L));
        assertFalse(shadow.matchesFlushedSampler(3, 0x8888L));

        // Buffer write at binding 0 invalidates sentinel
        shadow.recordFlushed(0, 3, 0, 0L, 0x9999L, 0, true);
        assertFalse(shadow.matchesFlushedSampler(3, 0x9999L));

        // Negative index is safely ignored
        shadow.recordFlushed(1, -1, 2, 0x1111L, 0L, 1, false);
        assertFalse(shadow.matchesFlushedImage(-1, 0x1111L));
    }

    @Test
    void uboResourceKeyAndReusableSingletonListMatchIrisSemantics() {
        assertEquals("Projection", VulkanBindingPlanPolicy.uboResourceKey("iris_Projection"));
        assertEquals("CustomUbo", VulkanBindingPlanPolicy.uboResourceKey("CustomUbo"));

        var list = new VulkanBindingPlanPolicy.ReusableSingletonList<String>();
        assertEquals(1, list.size());
        list.setValue("sliceA");
        assertEquals("sliceA", list.get(0));
        assertThrows(IndexOutOfBoundsException.class, () -> list.get(1));
        list.clearValue();
        assertNull(list.get(0));
    }

    @Test
    void computeArrayElementsResetsOnTypeChange() {
        assertArrayEquals(new int[]{0, 1, 0, 0, 1, 2},
                VulkanBindingPlanPolicy.computeArrayElements(List.of("A", "A", "B", "A", "A", "A")));
    }
}
