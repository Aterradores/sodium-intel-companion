package dev.sodiumintel;

import net.caffeinemc.mods.sodium.client.render.chunk.lists.CoordinateSectionVisitor;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.TraversableTree;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;

import java.util.Arrays;

/**
 * Materialize a read-only traversal on the calling thread. Every cull result keeps
 * its own compact data. Only the native hierarchy and its last immutable column array are reusable.
 * Used for the main 64³ tree of a verified Sodium 0.9.4 BaseBiForest.
 */
final class TraversalScratch extends TraversableTree {
    private static final ThreadLocal<TraversalScratch> AVAILABLE = new ThreadLocal<>();
    private static final boolean TRACE = Boolean.getBoolean("sodiumintel.anv_trace");
    private static boolean logged;
    // A prepared snapshot never mutates this array. A patch or later write uses
    // its own native delegate. Do not retain the snapshot, level or visitor.
    private long[] materialized;

    TraversalScratch(SectionColumns snapshot) {
        super(snapshot.baseX, snapshot.baseY, snapshot.baseZ);
    }

    static void visit(SectionColumns snapshot, CoordinateSectionVisitor visitor, Viewport view,
                      float searchDistance, boolean spherical) {
        var scratch = AVAILABLE.get();
        // Nested traversal must borrow different storage. Never retain a visitor
        // or a viewport if the native traversal or the visitor throws an exception.
        AVAILABLE.set(null);
        if (scratch == null || scratch.offsetX != snapshot.baseX || scratch.offsetY != snapshot.baseY
                || scratch.offsetZ != snapshot.baseZ) {
            scratch = new TraversalScratch(snapshot);
        } else if (TRACE && !logged) {
            logged = true;
            IntelCompanion.LOGGER.info("ANV native traversal reused");
        }
        scratch.update(snapshot);
        if (CpuAudit.ENABLED) CpuAudit.checkHierarchy(scratch.matchesNative(snapshot));
        // Let Sodium apply the current frustum and distance, then clear the
        // visitor and viewport before the scratch buffer becomes available.
        scratch.traverse(visitor, view, searchDistance, snapshot.distance, spherical);
        AVAILABLE.set(scratch);
    }

    /** Update the native hierarchy from two frozen snapshots with the same origin. */
    void update(SectionColumns snapshot) {
        long[] next = snapshot.columns;
        long[] previous = materialized;
        if (previous == next) return;
        if (previous != null && previous.length != next.length) {
            // Same origin but a different horizontal stride.
            Arrays.fill(tree, 0L);
            Arrays.fill(treeReduced, 0L);
            treeDoubleReduced = 0L;
            previous = null;
        }
        if (!Arrays.equals(previous, next)) {
            for (int i = 0; i < next.length; ++i) {
                long changed = previous == null ? next[i] : previous[i] ^ next[i];
                if (changed == 0) continue;
                int x = i / snapshot.side;
                int z = i % snapshot.side;
                do {
                    toggle(interleave6x3(x, Long.numberOfTrailingZeros(changed), z));
                    changed &= changed - 1;
                } while (changed != 0);
            }
        }
        materialized = next;
    }

    // In 0.9.4 every summary bit says whether its child word is non-empty.
    // One changed section toggles the parent only across an empty boundary.
    private void toggle(int bit) {
        int word = bit >>> 6;
        long oldWord = tree[word];
        long newWord = oldWord ^ (1L << (bit & 63));
        tree[word] = newWord;
        if (oldWord != 0 && newWord != 0) return;
        int block = word >>> 6;
        long oldSummary = treeReduced[block];
        long newSummary = oldSummary ^ (1L << (word & 63));
        treeReduced[block] = newSummary;
        if (oldSummary == 0 || newSummary == 0) treeDoubleReduced ^= 1L << block;
    }

    /** Tests and opt-in audit only. Rebuild using Sodium's normal add and prepare. */
    boolean matchesNative(SectionColumns snapshot) {
        var original = new TraversalScratch(snapshot);
        for (int i = 0; i < snapshot.columns.length; ++i) {
            long bits = snapshot.columns[i];
            while (bits != 0) {
                original.add(snapshot.baseX + i / snapshot.side,
                        snapshot.baseY + Long.numberOfTrailingZeros(bits), snapshot.baseZ + i % snapshot.side);
                bits &= bits - 1;
            }
        }
        original.prepareForTraversal();
        return treeDoubleReduced == original.treeDoubleReduced
                && Arrays.equals(treeReduced, original.treeReduced) && Arrays.equals(tree, original.tree);
    }
}
