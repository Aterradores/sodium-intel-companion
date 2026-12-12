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
        var view = new Viewport(new Frustum() {
            @Override public boolean testAab(float a, float b, float c, float d, float e, float f) { return true; }
            @Override public int intersectAab(float a, float b, float c, float d, float e, float f) {
                return org.joml.FrustumIntersection.INSIDE;
            }
            @Override public boolean testSection(float a, float b, float c) { return true; }
            @Override public boolean testSectionExpanded(float a, float b, float c, float d) { return true; }
        }, new org.joml.Vector3d((X + 9) * 16 + .25, (Y + 9) * 16 + .5, (Z + 9) * 16 + .75));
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
