package dev.sodiumintel;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecoveryTest {
    @Test void boundaries() {
        long m = 1L << 20;
        for (long n : new long[]{0, -1, 192*m+1, Long.MAX_VALUE})
            assertEquals(700*m, ArenaGrowthPolicy.choose(700*m,n));
        assertEquals(256*m, ArenaGrowthPolicy.choose(700*m,192*m));
        assertEquals(32*m, ArenaGrowthPolicy.choose(32*m,1));
    }
    @Test void freshSnapshots() {
        var map = new Int2ObjectOpenHashMap<Supplier<Integer>>();
        int[] n = {0};
        map.put(1, () -> ++n[0]);
        map.put(2, () -> null);
        int[] order = {1,2,1,1};
        var list = AttachmentViews.snapshot(order, map);
        assertEquals(java.util.Arrays.asList(1,null,2,3), list);
        assertEquals(4, AttachmentViews.snapshot(order, map).getFirst());
        assertEquals(1, list.getFirst());
        assertThrows(UnsupportedOperationException.class, () -> list.addAll(List.of()));
        assertThrows(UnsupportedOperationException.class, () -> list.remove(Integer.valueOf(10)));
    }
}
