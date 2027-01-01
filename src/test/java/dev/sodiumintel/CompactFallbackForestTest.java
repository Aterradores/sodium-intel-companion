package dev.sodiumintel;

import net.caffeinemc.mods.sodium.client.render.chunk.tree.TraversableBiForest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.TraversableTree;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.Tree;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;
import net.caffeinemc.mods.sodium.client.render.viewport.frustum.Frustum;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class CompactFallbackForestTest {
    private static final int X = -1900, Y = -17, Z = 41;

    @Test
    void restrictCompactStorageToSupportedDistances() {
        for (float distance : new float[]{Float.NaN, Float.POSITIVE_INFINITY, -1, 288.01f, 512}) {
            assertFalse(CompactFallbackForest.supports(distance));
            assertThrows(IllegalArgumentException.class, () -> new CompactFallbackForest(0, 0, 0, distance));
        }
        assertTrue(CompactFallbackForest.supports(0));
        assertTrue(CompactFallbackForest.supports(288));
    }

    @Test
    void exhaustivePointQueriesMatchSodiumBeforeAndAfterPreparation() {
        var rng = new Random(2603);
        for (float distance : new float[]{0, 15.5f, 128, 180.5f, 288}) {
            var nativeTree = new TraversableBiForest(X, Y, Z, distance);
            var compact = new CompactFallbackForest(X, Y, Z, distance);
            int width = 2 * (int) Math.ceil(distance / 16.0f) + 3;
            for (int i = 0; i < 2000; i++) {
                int x = X + rng.nextInt(width), y = Y + rng.nextInt(64), z = Z + rng.nextInt(width);
                compact.add(x, y, z);
                nativeTree.add(x, y, z);
            }
            for (int k = 0; k < 3; k++) {
                compareCube(nativeTree, compact);
                nativeTree.prepareForTraversal();
                compact.prepareForTraversal();
            }
        }
    }

    @Test
    void delegatesOverflowPatchesAndMutationsOnPreparedSnapshots() {
        for (int[] delta : new int[][]{{19, 0, 0}, {63, 63, 63}, {64, 1, 5}, {67, 2, 67},
                {65, 5, 3}, {68, 42, 65}, {3, -1, 3}, {2, 64, 4}, {-1, 6, 7}}) {
            var nativeTree = new TraversableBiForest(X, Y, Z, 128);
            var compact = new CompactFallbackForest(X, Y, Z, 128);
            // Duplicate, sign bit and final column.
            for (int y : new int[]{0, 47, 63, 63}) {
                compact.add(X + 18, Y + y, Z + 18);
                nativeTree.add(X + 18, Y + y, Z + 18);
            }
            compact.add(X + delta[0], Y + delta[1], Z + delta[2]);
            nativeTree.add(X + delta[0], Y + delta[1], Z + delta[2]);
            nativeTree.prepareForTraversal();
            compact.prepareForTraversal();
            compareCube(nativeTree, compact);
            assertEquals(nativeTree.addPatch(X + 2, Y, Z + 8), compact.addPatch(X + 2, Y, Z + 8));
            assertEquals(nativeTree.addPatch(X + 2, Y, Z + 8), compact.addPatch(X + 2, Y, Z + 8));
            compareCube(nativeTree, compact);
        }
    }

    @Test
    void lateOperationsPreserveVisibilityAndSubsequentFrameIndependence() {
        for (int option = 0; option < 3; option++) {
            var nativeTree = new TraversableBiForest(X, Y, Z, 128);
            var compact = new CompactFallbackForest(X, Y, Z, 128);
            compact.add(X, Y, Z);
            nativeTree.add(X, Y, Z);
            nativeTree.prepareForTraversal();
            compact.prepareForTraversal();
            var nextFrame = new CompactFallbackForest(X, Y, Z, 128);
            nextFrame.add(X + 2, Y, Z);
            nextFrame.prepareForTraversal();
            assertEquals(Tree.NOT_PRESENT, nextFrame.getPresence(X, Y, Z));
            assertEquals(Tree.PRESENT, compact.getPresence(X, Y, Z));
            if (option == 0) {
                nativeTree.add(X + 16, Y + 35, Z);
                compact.add(X + 16, Y + 35, Z);
            } else if (option == 1) {
                assertEquals(nativeTree.addPatch(X + 1, Y + 7, Z), compact.addPatch(X + 1, Y + 7, Z));
            } else {
                assertEquals(nativeTree.add(X + 1, Y, Z, TraversableTree::add),
                        compact.add(X + 1, Y, Z, TraversableTree::add));
            }
            compareCube(nativeTree, compact);
            nativeTree.prepareForTraversal();
            compact.prepareForTraversal();
            compareCube(nativeTree, compact);
        }
    }

    @Test
    void traversalDelegatesToSodiumWithSameOrderAndCoverage() {
        var view = testView();
        for (boolean spherical : new boolean[]{false, true}) {
            var nativeTree = new TraversableBiForest(X, Y, Z, 128);
            var compact = new CompactFallbackForest(X, Y, Z, 128);
            for (int dx = 3; dx <= 15; dx++) {
                for (int dz = 2; dz <= 16; dz++) {
                    int y = Y + 6 + (dx + dz) % 7;
                    nativeTree.add(X + dx, y, Z + dz);
                    compact.add(X + dx, y, Z + dz);
                }
            }
            nativeTree.prepareForTraversal();
            compact.prepareForTraversal();
            var expected = new java.util.ArrayList<String>();
            var actual = new java.util.ArrayList<String>();
            nativeTree.traverse((x,y,z) -> expected.add(x + "/" + y + "/" + z), view, 128, spherical);
            compact.traverse((x,y,z) -> actual.add(x + "/" + y + "/" + z), view, 128, spherical);
            assertFalse(expected.isEmpty());
            assertEquals(expected, actual);
            compareCube(nativeTree, compact);
        }
    }

    private static Viewport testView() {
        return new Viewport(new Frustum() {
            @Override public boolean testAab(float a, float b, float c, float d, float e, float f) { return true; }
            @Override public int intersectAab(float a, float b, float c, float d, float e, float f) {
                return org.joml.FrustumIntersection.INSIDE;
            }
            @Override public boolean testSection(float a, float b, float c) { return true; }
            @Override public boolean testSectionExpanded(float a, float b, float c, float d) { return true; }
        }, new org.joml.Vector3d((X + 9) * 16 + .25, (Y + 9) * 16 + .5, (Z + 9) * 16 + .75));
    }

    private static java.util.List<String> visited(
            net.caffeinemc.mods.sodium.client.render.chunk.tree.TraversableForest<TraversableTree> forest,
            Viewport view, float distance, boolean spherical) {
        var result = new java.util.ArrayList<String>();
        forest.traverse((x, y, z) -> result.add(x + "/" + y + "/" + z), view, distance, spherical);
        return result;
    }

    @Test
    void reusedTraversalMatchesNativeAfterCameraMovesEmptyFramesAndPatches() {
        var random = new Random(621);
        var view = testView();
        for (int frame = 0; frame < 120; ++frame) {
            int x = X + (frame / 12) % 3, z = Z - (frame / 27) % 2;
            float buildDistance = frame % 5 == 0 ? 96 : 128;
            var compact = new CompactFallbackForest(x, Y, z, buildDistance, true);
            var original = new TraversableBiForest(x, Y, z, buildDistance);
            int count = frame % 7 == 0 ? 0 : random.nextInt(5, 300);
            for (int i = 0; i < count; ++i) {
                int px = x + random.nextInt(compact.side);
                int py = Y + random.nextInt(64);
                int pz = z + random.nextInt(compact.side);
                original.add(px, py, pz);
                compact.add(px, py, pz);
            }
            original.prepareForTraversal();
            compact.prepareForTraversal();
            for (boolean spherical : new boolean[]{false, true}) {
                float distance = spherical ? 76 : 128;
                var expected = visited(original, view, distance, spherical);
                assertEquals(expected, visited(compact, view, distance, spherical), "frame " + frame);
                if (count == 0) assertTrue(expected.isEmpty());
            }
            if (frame % 3 == 0) {
                assertEquals(original.addPatch(X+7, Y+9, Z+7), compact.addPatch(X+7, Y+9, Z+7));
                assertEquals(visited(original, view, 130, true), visited(compact, view, 130, true));
            }
        }
    }

    @Test
    void equalWorldColumnsCanBeRevisitedButAnyBitOrOriginChangeTakesEffect() {
        var view = testView();
        for (int shift : new int[]{0, 1, -1, 0}) {
            int x = X + shift;
            for (int marker : new int[]{0, 0, 1, 1, 2, 1, 0}) {
                var forest = new CompactFallbackForest(x, Y, Z, 128, true);
                var nativeTree = new TraversableBiForest(x, Y, Z, 128);
                for (int dx = 2; dx < 17; ++dx) {
                    forest.add(x + dx, Y + 9, Z + 9);
                    nativeTree.add(x + dx, Y + 9, Z + 9);
                }
                if (marker > 0) {
                    forest.add(x + 16, Y + 9 + marker, Z + 9);
                    nativeTree.add(x + 16, Y + 9 + marker, Z + 9);
                }
                forest.prepareForTraversal();
                nativeTree.prepareForTraversal();
                for (boolean sphere : new boolean[]{true,false}) {
                    var expected = visited(nativeTree, view, 128, sphere);
                    assertFalse(expected.isEmpty());
                    assertEquals(expected, visited(forest, view, 128, sphere));
                }
                // Expanding this snapshot cannot contaminate the next one.
                forest.addPatch(x + 8, Y + 9, Z + 7);
                nativeTree.addPatch(x + 8, Y + 9, Z + 7);
                assertEquals(visited(nativeTree, view, 128, false), visited(forest, view, 128, false));
            }
        }
    }

    @Test
    void incrementalHierarchyMatchesEveryNativeWordOnDenseSparseAndEmptyTransitions() {
        var random = new Random(620363);
        var start = new CompactFallbackForest(X, Y, Z, 96, true);
        var scratch = new TraversalScratch(start);
        for (int distance : new int[]{96, 128, 288, 0, 88, 280, 96}) {
            for (int frame = 0; frame < 56; ++frame) {
                var current = new CompactFallbackForest(X, Y, Z, distance, true);
                if (frame % 14 == 1 || frame % 14 == 2) {
                    for (int x = 0; x < current.side; x++) for (int z = 0; z < current.side; z++) {
                        for (int y = 0; y < 64; y++) current.add(X + x, Y + y, Z + z);
                    }
                } else if (frame % 14 != 0) {
                    int count = random.nextInt(1, current.columns.length * 2);
                    for (int j = 0; j < count; j++) {
                        current.add(X + random.nextInt(current.side), Y + random.nextInt(64),
                                Z + random.nextInt(current.side));
                    }
                    current.add(X + current.side - 1, Y + 63, Z + current.side - 1);
                }
                current.prepareForTraversal();
                scratch.update(current);
                scratch.update(current);
                assertTrue(scratch.matchesNative(current), "frame " + frame + " at " + distance);
            }
        }
    }

    @Test
    void lastRemovalClearsEverySummaryBitEvenAcrossNonzeroWords() {
        var first = new CompactFallbackForest(X, Y, Z, 288, true);
        var scratch = new TraversalScratch(first);
        int[] edge = {0,3,4,15,16,31,32,38};
        for (int x : edge) for (int z : edge) {
            for (int count : new int[]{0,1,2,3,4,3,2,1,0}) {
                var current = new CompactFallbackForest(X, Y, Z, 288, true);
                int[] heights = {63,62,59,0};
                for (int i = 0; i < count; ++i) current.add(X+x, Y+heights[i], Z+z);
                current.prepareForTraversal();
                scratch.update(current);
                assertTrue(scratch.matchesNative(current));
                if (count == 0) assertEquals(0, scratch.treeDoubleReduced);
            }
        }
    }

    @Test
    void nestedAndFailedVisitsLeaveNoBorrowedState() {
        var view = testView();
        var outer = new CompactFallbackForest(X, Y, Z, 128, true);
        var nested = new CompactFallbackForest(X, Y, Z, 128, true);
        var reference = new TraversableBiForest(X, Y, Z, 128);
        for (int dx = 4; dx < 14; dx++) {
            outer.add(X+dx, Y+9, Z+8);
            reference.add(X+dx, Y+9, Z+8);
        }
        nested.add(X+9, Y+9, Z+10);
        outer.prepareForTraversal();
        reference.prepareForTraversal();
        nested.prepareForTraversal();
        var expected = visited(reference, view, 128, false);
        var expectedInner = visited(nested, view, 128, false);
        assertEquals(1, expectedInner.size());
        assertTrue(expected.size() > 1);
        var collected = new java.util.ArrayList<String>();
        outer.traverse((x, y, z) -> {
            collected.add(x + "/" + y + "/" + z);
            assertEquals(expectedInner, visited(nested, view, 128, false));
        }, view, 128, false);
        assertEquals(expected, collected);
        assertThrows(IllegalStateException.class, () -> outer.traverse((x, y, z) -> {
            throw new IllegalStateException("visitor failed");
        }, view, 128, false));
        assertEquals(expectedInner, visited(nested, view, 128, false));
        assertEquals(expected, visited(outer, view, 128, false));
    }

    @Test
    void concurrentReadersHaveIndependentScratchTrees() throws Exception {
        var compact = new CompactFallbackForest(X, Y, Z, 128, true);
        var original = new TraversableBiForest(X, Y, Z, 128);
        for (int dx = 2; dx <= 16; dx++) for (int dz = 2; dz <= 16; dz++) {
            compact.add(X+dx, Y+9, Z+dz);
            original.add(X+dx, Y+9, Z+dz);
        }
        compact.prepareForTraversal();
        original.prepareForTraversal();
        var expected = visited(original, testView(), 128, false);
        try (var executor = java.util.concurrent.Executors.newFixedThreadPool(4)) {
            var tasks = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int i=0; i<4; ++i) tasks.add(executor.submit(() -> {
                var view = testView();
                for (int j=0; j<24; ++j) assertEquals(expected, visited(compact, view, 128, false));
            }));
            for (var task : tasks) task.get();
        }
    }

    private static void compareCube(TraversableBiForest reference, CompactFallbackForest compact) {
        for (int x = X - 1; x <= X + 68; x++) {
            for (int y = Y - 1; y <= Y + 64; y++) {
                for (int z = Z - 1; z <= Z + 68; z++) {
                    int expected = reference.getPresence(x, y, z);
                    int actual = compact.getPresence(x, y, z);
                    if (expected != actual) fail(x + "/" + y + "/" + z + " expected " + expected + " got " + actual);
                }
            }
        }
    }
}
