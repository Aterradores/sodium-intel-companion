package dev.sodiumintel;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class AttachmentViewsTest {
    @Test
    void emptyAndPairAreImmutableNullableSnapshots() {
        var map = new Int2ObjectOpenHashMap<Supplier<String>>();
        map.put(1, () -> null);
        map.put(2, () -> "second");
        var pair = AttachmentViews.snapshot(new int[]{1, 2}, map);
        map.clear();
        assertTrue(pair.contains(null));
        assertTrue(pair.contains("second"));
        assertFalse(pair.contains("other"));
        assertEquals(0, pair.indexOf(null));
        assertEquals(1, pair.indexOf("second"));
        assertEquals(-1, pair.indexOf("other"));
        assertEquals(0, pair.lastIndexOf(null));
        assertEquals(1, pair.lastIndexOf("second"));
        assertEquals(Arrays.asList(null, "second"), pair);
        assertThrows(IndexOutOfBoundsException.class, () -> pair.get(2));
        assertThrows(UnsupportedOperationException.class, () -> pair.set(0, "x"));
        assertThrows(UnsupportedOperationException.class, () -> pair.removeIf(x -> false));
        assertThrows(UnsupportedOperationException.class, () -> pair.removeAll(List.of()));
        assertThrows(UnsupportedOperationException.class, () -> pair.retainAll(pair));
        assertThrows(UnsupportedOperationException.class, () -> pair.replaceAll(x -> x));
        assertThrows(UnsupportedOperationException.class, () -> pair.sort(null));
        assertThrows(UnsupportedOperationException.class, pair::clear);
        assertThrows(UnsupportedOperationException.class, () -> pair.subList(0, 0).clear());
        assertThrows(UnsupportedOperationException.class, () -> AttachmentViews.snapshot(new int[0], map).clear());
    }
    @Test
    void currentSuppliersRunOncePerOccurrenceAndInOrder() {
        var map = new Int2ObjectOpenHashMap<Supplier<Integer>>();
        var log = new ArrayList<Integer>();
        for (int i = 0; i < 20; i++) {
            int key = i;
            map.put(i, () -> { log.add(key); return key == 0 ? null : Integer.valueOf(log.size() + key); });
        }
        var rng = new Random(101);
        for (int n = 0; n <= 32; n++) {
            int[] buffers = rng.ints(n, 0, 20).toArray();
            var expected = Arrays.stream(buffers).mapToObj(id -> map.get(id).get()).toList();
            var order = List.copyOf(log);
            log.clear();
            var actual = AttachmentViews.snapshot(buffers, map);
            assertEquals(expected, actual);
            assertEquals(order, log);
            log.clear();
            assertThrows(UnsupportedOperationException.class, () -> actual.add(1));
            assertThrows(UnsupportedOperationException.class, actual::clear);
        }
    }

    @Test
    void oldSnapshotUnaffectedByResizingFlipsAndNulls() {
        var map = new Int2ObjectOpenHashMap<Supplier<String>>();
        map.put(1, () -> "old");
        map.put(3, () -> null);
        var targets = new int[]{1, 3, 1};
        var previous = AttachmentViews.snapshot(targets, map);
        map.put(1, () -> "current");
        targets[0] = 3;
        assertEquals(Arrays.asList(null, null, "current"), AttachmentViews.snapshot(targets, map));
        assertNull(AttachmentViews.snapshot(new int[]{3}, map).getFirst());
        map.clear();
        assertEquals(Arrays.asList("old", null, "old"), previous);
    }

    @Test
    void failureStopsAtFirstMissingBindingOrThrowingSupplier() {
        var map = new Int2ObjectOpenHashMap<Supplier<String>>();
        var calls = new ArrayList<Integer>();
        var failure = new IllegalStateException("closed attachment");
        map.put(0, () -> { calls.add(0); return "texture"; });
        map.put(1, () -> { throw failure; });
        assertEquals("missing attachment 2", assertThrows(NullPointerException.class,
                () -> AttachmentViews.snapshot(new int[]{0, 2, 1, 0}, map)).getMessage());
        assertEquals(List.of(0), calls);
        assertSame(failure, assertThrows(IllegalStateException.class,
                () -> AttachmentViews.snapshot(new int[]{1, 0}, map)));
        assertEquals(List.of(0), calls);
    }
}
