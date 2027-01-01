package dev.sodiumintel;

import net.caffeinemc.mods.sodium.client.render.chunk.lists.CoordinateSectionVisitor;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.Forest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.TraversableBiForest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.TraversableForest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.TraversableTree;
import net.caffeinemc.mods.sodium.client.render.viewport.Viewport;

/**
 * Visibility snapshot for the fallback collector and asynchronous cull results.
 * Sodium can choose any of the latter for traversal, so we defer construction of its
 * native hierarchy until a traversal, patch or out-of-footprint write needs it.
 * Each snapshot owns its columns even while the next frame is being built.
 */
public final class CompactFallbackForest extends SectionColumns implements TraversableForest<TraversableTree> {
    private final boolean useScratch;
    private boolean prepared;
    private volatile TraversableBiForest delegate;
    private final TraversableBiForest reference;

    public CompactFallbackForest(int x, int y, int z, float distance) {
        this(x, y, z, distance, false);
    }

    public CompactFallbackForest(int x, int y, int z, float distance, boolean useScratch) {
        super(x, y, z, distance);
        this.useScratch = useScratch;
        this.reference = CpuAudit.ENABLED ? new TraversableBiForest(x, y, z, distance) : null;
    }

    @Override
    public void add(int x, int y, int z) {
        var nativeTree = delegate;
        if (nativeTree != null) {
            nativeTree.add(x, y, z);
            return;
        }
        if (prepared || !mark(x, y, z)) {
            expand().add(x, y, z);
            return;
        }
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
        // The native traversable hierarchy exposes no entries until preparation.
        int result = presence(x, y, z, prepared);
        if (CpuAudit.ENABLED) return CpuAudit.checkPresence(result, reference.getPresence(x, y, z));
        return result;
    }

    // Keep Sodium's native visitation order and patch behavior. Publish after replay.
    private synchronized TraversableBiForest expand() {
        if (delegate != null) return delegate;
        var full = new TraversableBiForest(baseX, baseY, baseZ, distance);
        replay(full);
        if (prepared) full.prepareForTraversal();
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
        if (useScratch && prepared && delegate == null) {
            TraversalScratch.visit(this, visitor, viewport, distance, spherical);
        } else {
            expand().traverse(visitor, viewport, distance, spherical);
        }
    }
}
