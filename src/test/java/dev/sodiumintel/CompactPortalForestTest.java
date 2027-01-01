package dev.sodiumintel;

import net.caffeinemc.mods.sodium.client.render.chunk.tree.Forest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.Tree;
import org.junit.jupiter.api.Test;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class CompactPortalForestTest {
    private static final int X = -41, Y = -12, Z = 800;
    private static final float D = 96;

    // Test the real private implementation, including its fallback to the secondary cube.
    @SuppressWarnings("unchecked")
    private static Forest<Tree> nativePortal() {
        try {
            var type = Class.forName("net.caffeinemc.mods.sodium.client.render.chunk.occlusion.RayOcclusionSectionTree$PortalBiForest");
            var constructor = type.getDeclaredConstructor(int.class, int.class, int.class, float.class);
            constructor.setAccessible(true);
            return (Forest<Tree>) constructor.newInstance(X, Y, Z, D);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError(error);
        }
    }

    private static void compare(Forest<Tree> expected, Forest<Tree> result) {
        for (int x = X-1; x <= X+68; x++) for (int y = Y-1; y <= Y+64; y++) for (int z = Z-1; z <= Z+68; z++) {
            int nativeState = expected.getPresence(x, y, z);
            int compactState = result.getPresence(x, y, z);
            if (nativeState != compactState) fail(x + "/" + y + "/" + z + " " + nativeState + " vs " + compactState);
        }
    }

    @Test void raysSeeEveryWriteImmediatelyWithoutAllocatingAFullTree() {
        var expected = nativePortal();
        var count = new AtomicInteger();
        var result = new CompactPortalForest<>(X, Y, Z, D, () -> { count.incrementAndGet(); return nativePortal(); });
        var random = new Random(620363);
        assertEquals(15 * 15, result.columns.length);
        compare(expected, result);
        for (int i = 0; i < 12_000; i++) {
            int x = X + random.nextInt(15), y = Y + random.nextInt(64), z = Z + random.nextInt(15);
            expected.add(x, y, z);
            result.add(x, y, z);
            assertEquals(Tree.PRESENT, result.getPresence(x, y, z));
            assertEquals(expected.getPresence(x, y+1, z), result.getPresence(x, y+1, z));
        }
        compare(expected, result);
        assertEquals(CpuAudit.ENABLED ? 1 : 0, count.get());
    }

    @Test void overflowAndSecondaryCubeMatchSodiumAfterReplay() {
        for (int[] edge : new int[][]{{15, 4, 0}, {0, 64, 0}, {-1, 0, 0}, {4, 14, 66}, {68, 63, 68}}) {
            var expected = nativePortal();
            var result = new CompactPortalForest<>(X, Y, Z, D, CompactPortalForestTest::nativePortal);
            for (var tree : java.util.List.of(expected, result)) {
                tree.add(X, Y+63, Z);
                tree.add(X+14, Y+31, Z+14);
                tree.add(X+edge[0], Y+edge[1], Z+edge[2]);
                tree.add(X+65, Y+1, Z+5);
            }
            compare(expected, result);
        }
    }

    @Test void customOperationReceivesTheRealFlatTreeOnlyOncePerExpansion() {
        var count = new AtomicInteger();
        var expected = nativePortal();
        var result = new CompactPortalForest<>(X, Y, Z, D, () -> { count.incrementAndGet(); return nativePortal(); });
        var other = new CompactPortalForest<>(X, Y, Z, D, CompactPortalForestTest::nativePortal);
        expected.add(X, Y, Z);
        result.add(X, Y, Z);
        for (int i : new int[]{0, 1, 63, 66, 1}) {
            boolean actual = result.add(X + i, Y, Z + 5, (tree, x, y, z) -> {
                assertEquals("FlatTree", tree.getClass().getSimpleName());
                return tree.add(x, y, z);
            });
            assertEquals(expected.add(X + i, Y, Z + 5, Tree::add), actual);
        }
        assertEquals(CpuAudit.ENABLED ? 2 : 1, count.get());
        assertEquals(Tree.NOT_PRESENT, other.getPresence(X, Y, Z));
        compare(expected, result);
    }

    @Test void unsupportedAndNonFiniteDistancesAreRejected() {
        for (float distance : new float[]{-1, 289, Float.NaN, Float.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () ->
                    new CompactPortalForest<>(X, Y, Z, distance, CompactPortalForestTest::nativePortal));
        }
    }
}
