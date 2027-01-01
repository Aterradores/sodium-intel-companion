package dev.sodiumintel;

import net.caffeinemc.mods.sodium.client.render.chunk.tree.Forest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.Tree;
import java.util.function.Supplier;

/**
 * The portal forest belongs to a single ray cull. Unlike the traversable trees,
 * a FlatTree must expose additions to later rays immediately. The factory keeps
 * Sodium's private FlatTree type and the exact secondary-tree behavior intact.
 */
public final class CompactPortalForest<T extends Tree> extends SectionColumns implements Forest<T> {
    private final Supplier<Forest<T>> factory;
    private final Forest<T> reference;
    private Forest<T> delegate;

    public CompactPortalForest(int x, int y, int z, float distance, Supplier<Forest<T>> factory) {
        super(x, y, z, distance);
        this.factory = factory;
        this.reference = CpuAudit.ENABLED ? factory.get() : null;
    }

    @Override
    public void add(int x, int y, int z) {
        if (delegate != null) {
            delegate.add(x, y, z);
        } else if (!mark(x, y, z)) {
            expand().add(x, y, z);
        } else if (CpuAudit.ENABLED) {
            reference.add(x, y, z);
        }
    }

    @Override
    public int getPresence(int x, int y, int z) {
        if (delegate != null) return delegate.getPresence(x, y, z);
        int result = presence(x, y, z, true);
        return CpuAudit.ENABLED ? CpuAudit.checkPresence(result, reference.getPresence(x, y, z)) : result;
    }

    @Override
    public boolean add(int x, int y, int z, Forest.TreeAddMethod<T> op) {
        return expand().add(x, y, z, op);
    }

    private Forest<T> expand() {
        if (delegate == null) {
            var full = factory.get();
            replay(full);
            delegate = full;
        }
        return delegate;
    }
}
