package dev.sodiumintel;

import net.caffeinemc.mods.sodium.client.render.chunk.lists.CoordinateSectionVisitor;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.Forest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.TraversableBiForest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.TraversableForest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.TraversableTree;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.Tree;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;

/**
 * Visibility snapshot for Sodium 0.9.4's FallbackVisibleChunkCollector only.
 * renderOutOfGraph traverses a different forest to build the ordered render list.
 * The common path here is append, prepare, then point queries. Each snapshot owns
 * its columns, even when the next frame has already started building another one.
 */
public final class CompactFallbackForest implements TraversableForest<TraversableTree> {
    private final int baseX, baseY, baseZ, side;
    private final float distance;
    private final long[] columns;
    private boolean prepared;
    private volatile TraversableBiForest delegate;
    private final TraversableBiForest reference;

    public static boolean supports(float distance) {
        return distance >= 0.0f && distance <= 288.0f;
    }

    public CompactFallbackForest(int x, int y, int z, float distance) {
        if (!supports(distance)) throw new IllegalArgumentException("Unsupported build distance");
        this.baseX = x;
        this.baseY = y;
        this.baseZ = z;
        this.distance = distance;
        // AbstractSectionVisitor uses camera chunk - (ceil(distance/16) + 1).
        this.side = 2 * (int) Math.ceil(distance / 16.0f) + 3;
        this.columns = new long[side * side];
        this.reference = CpuAudit.ENABLED ? new TraversableBiForest(x, y, z, distance) : null;
        if (CpuAudit.ENABLED) CpuAudit.forestCreated();
    }

    @Override
    public void add(int x, int y, int z) {
        var nativeTree = delegate;
        if (nativeTree != null) {
            nativeTree.add(x, y, z);
            return;
        }
        int dx = x - baseX, dy = y - baseY, dz = z - baseZ;
        if (prepared || (dx | dy | dz) < 0 || dx >= side || dz >= side || dy >= 64) {
            expand().add(x, y, z);
            return;
        }
        columns[dx * side + dz] |= 1L << dy;
        if (CpuAudit.ENABLED) reference.add(x, y, z);
    }

    @Override
    public void prepareForTraversal() {
        var nativeTree = delegate;
        if (nativeTree != null) {
            nativeTree.prepareForTraversal();
            return;
        }
        prepared = true;
        if (CpuAudit.ENABLED) {
            reference.prepareForTraversal();
            // Include absent locations even when this frame has no later visibility queries.
            for (int i = 0; i < columns.length; i++) {
                long bits = columns[i] | (1L << (i & 63));
                while (bits != 0) {
                    getPresence(baseX + i / side, baseY + Long.numberOfTrailingZeros(bits), baseZ + i % side);
                    bits &= bits - 1;
                }
            }
        }
    }

    @Override
    public int getPresence(int x, int y, int z) {
        var nativeTree = delegate;
        if (nativeTree != null) return nativeTree.getPresence(x, y, z);
        int dx = x - baseX, dy = y - baseY, dz = z - baseZ;
        // The three-state contract covers the entire native 64-cube. Before
        // prepareForTraversal the native hierarchy has no visible entries.
        int result;
        if (Tree.isOutOfBounds(dx, dy, dz)) {
            result = Tree.OUT_OF_BOUNDS;
        } else if (!prepared || dx >= side || dz >= side || (columns[dx * side + dz] & (1L << dy)) == 0) {
            result = Tree.NOT_PRESENT;
        } else {
            result = Tree.PRESENT;
        }
        if (CpuAudit.ENABLED) return CpuAudit.checkPresence(result, reference.getPresence(x, y, z));
        return result;
    }

    // Patches, custom add operations, secondary coverage and ordered traversal
    // are uncommon here. Replay once and keep Sodium in charge from then on.
    private synchronized TraversableBiForest expand() {
        if (delegate != null) return delegate;
        var full = new TraversableBiForest(baseX, baseY, baseZ, distance);
        for (int i = 0; i < columns.length; i++) {
            long bits = columns[i];
            while (bits != 0) {
                full.add(baseX + i / side, baseY + Long.numberOfTrailingZeros(bits), baseZ + i % side);
                bits &= bits - 1;
            }
        }
        if (prepared) full.prepareForTraversal();
        if (CpuAudit.ENABLED) CpuAudit.forestExpanded();
        delegate = full;
        return full;
    }

    @Override
    public boolean add(int x, int y, int z, Forest.TreeAddMethod<TraversableTree> operation) {
        return expand().add(x, y, z, operation);
    }

    @Override
    public boolean addPatch(int x, int y, int z) {
        return expand().addPatch(x, y, z);
    }

    @Override
    public void traverse(CoordinateSectionVisitor visitor, Viewport viewport, float distance, boolean spherical) {
        expand().traverse(visitor, viewport, distance, spherical);
    }
}
