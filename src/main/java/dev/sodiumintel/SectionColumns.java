package dev.sodiumintel;

import net.caffeinemc.mods.sodium.client.render.chunk.tree.Forest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.Tree;

/** The compact footprint fits inside the main 64³ tree of Sodium 0.9.4's BaseBiForest. */
abstract class SectionColumns {
    final int baseX, baseY, baseZ, side;
    final float distance;
    final long[] columns;

    public static boolean supports(float distance) {
        return distance >= 0.0f && distance <= 288.0f;
    }

    SectionColumns(int x, int y, int z, float distance) {
        if (!supports(distance)) throw new IllegalArgumentException("Unsupported build distance");
        this.baseX = x;
        this.baseY = y;
        this.baseZ = z;
        this.distance = distance;
        // AbstractSectionVisitor uses camera chunk - (ceil(distance/16) + 1).
        this.side = 2 * (int) Math.ceil(distance / 16.0f) + 3;
        this.columns = new long[side * side];
        if (CpuAudit.ENABLED) CpuAudit.forestCreated();
    }

    final boolean mark(int x, int y, int z) {
        int dx = x - baseX, dy = y - baseY, dz = z - baseZ;
        if ((dx | dy | dz) < 0 || dx >= side || dz >= side || dy >= 64) return false;
        columns[dx * side + dz] |= 1L << dy;
        return true;
    }

    final int presence(int x, int y, int z, boolean visible) {
        int dx = x - baseX, dy = y - baseY, dz = z - baseZ;
        // A point outside this compact footprint can still be in Sodium's main cube.
        if (Tree.isOutOfBounds(dx, dy, dz)) return Tree.OUT_OF_BOUNDS;
        if (!visible || dx >= side || dz >= side || (columns[dx * side + dz] & (1L << dy)) == 0)
            return Tree.NOT_PRESENT;
        return Tree.PRESENT;
    }

    final void replay(Forest<?> full) {
        for (int i = 0; i < columns.length; i++) {
            long bits = columns[i];
            while (bits != 0) {
                full.add(baseX + i / side, baseY + Long.numberOfTrailingZeros(bits), baseZ + i % side);
                bits &= bits - 1;
            }
        }
        if (CpuAudit.ENABLED) CpuAudit.forestExpanded();
    }
}
