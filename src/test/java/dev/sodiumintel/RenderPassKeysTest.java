package dev.sodiumintel;

import dev.sodiumintel.mixin.IntelMixinPlugin;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static dev.sodiumintel.DriverPlan.Feature.IRIS_VIEWS;
import static org.junit.jupiter.api.Assertions.*;

class RenderPassKeysTest {
    @Test
    void keyIncludesOrderDepthLoadAndLayoutAndUsesSnapshots() {
        var keys = new RenderPassKeys();
        int[] formats = {3, 9};
        int[] loads = {1, 0};
        Object original = new Object();
        keys.remember(formats, 7, loads, 2, 5, original);
        formats[0] = 4;
        loads[1] = 1;
        int[] f = {3, 9}, l = {1, 0};
        assertSame(original, keys.find(f, 7, l, 2, 5));
        assertNull(keys.find(formats, 7, l, 2, 5));
        assertNull(keys.find(f, 7, loads, 2, 5));
        assertNull(keys.find(new int[]{9, 3}, 7, new int[]{0, 1}, 2, 5));
        assertNull(keys.find(f, 0, l, 2, 5));
        assertNull(keys.find(f, 7, l, 0, 5));
        assertNull(keys.find(f, 7, l, 2, 1));
        assertNull(new RenderPassKeys().find(f, 7, l, 2, 5));
    }

    @Test
    void evictionFallsBackAndInvalidInputsDoNotMatch() {
        assertFalse(RenderPassKeys.eligible(null, new int[0]));
        assertFalse(RenderPassKeys.eligible(new int[1], null));
        assertFalse(RenderPassKeys.eligible(new int[1], new int[0]));
        assertFalse(RenderPassKeys.eligible(new int[9], new int[9]));
        int[] none = {};
        assertTrue(RenderPassKeys.eligible(none, none));
        var keys = new RenderPassKeys();
        for (int i = 0; i <= RenderPassKeys.CAPACITY; i++) keys.remember(none, i, none, 1, 1, i);
        assertNull(keys.find(none, 0, none, 1, 1));
        assertEquals(1, keys.find(none, 1, none, 1, 1));
        assertEquals(RenderPassKeys.CAPACITY, keys.find(none, RenderPassKeys.CAPACITY, none, 1, 1));
    }

    @Test
    void thirtyCyclicPassesExceedNinetyFivePercentIncludingColdMisses() {
        var keys = new RenderPassKeys();
        Object[] passes = new Object[30];
        for (int i = 0; i < passes.length; i++) passes[i] = new Object();
        int[] formats = {3, 9}, loads = {1, 0};
        int hits = 0;
        for (int frame = 0; frame < 100; frame++) {
            for (int i = 0; i < passes.length; i++) {
                formats[0] = i;
                Object hit = keys.find(formats, 7, loads, 2, 5);
                if (hit == null) keys.remember(formats, 7, loads, 2, 5, passes[i]);
                else {
                    assertSame(passes[i], hit);
                    hits++;
                }
            }
        }
        assertTrue(hits / 3000.0 > 0.95);
        assertEquals(2970, hits);
    }

    @Test
    void evictionRespectsRecentHitsAndReplacingAKeyConsumesNoSlot() {
        var keys = new RenderPassKeys();
        int[] none = {};
        for (int i = 0; i < RenderPassKeys.CAPACITY; i++) keys.remember(none, i, none, 1, 1, i);
        assertEquals(0, keys.find(none, 0, none, 1, 1));
        keys.remember(none, 2, none, 1, 1, "new");
        keys.remember(none, 2, none, 1, 1, null);
        keys.remember(none, 99, none, 1, 1, "extra");
        assertNull(keys.find(none, 1, none, 1, 1));
        assertEquals(0, keys.find(none, 0, none, 1, 1));
        assertEquals("new", keys.find(none, 2, none, 1, 1));
        assertEquals(3, keys.find(none, 3, none, 1, 1));
    }

    @Test
    void requiresAnvViewsAndSupportedIris() {
        var options = new IntelSettings.Values(true, false, IntelSettings.Mode.AUTO, Map.of());
        var linux = DriverPlan.startup(options, "Linux");
        var off = DriverPlan.startup(options.withChoice(IRIS_VIEWS, IntelSettings.Choice.OFF), "Linux");
        for (String hook : List.of("AnvRenderPassKeysMixin", "AnvWorldResourcesMixin", "AnvTextureLookupMixin")) {
            assertTrue(linux.allowsMixin(hook));
            assertFalse(off.allowsMixin(hook));
            assertFalse(DriverPlan.startup(options, "Windows 11").allowsMixin(hook));
            assertFalse(new IntelMixinPlugin(linux, ignored -> {}, id -> "unsupported")
                    .shouldApplyMixin("test", "dev.sodiumintel.mixin." + hook));
        }
    }
}
