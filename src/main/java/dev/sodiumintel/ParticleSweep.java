package dev.sodiumintel;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.CollisionGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Conservative empty-path test for 26.3 Particle.move. Render thread only. */
public final class ParticleSweep {
    private static final double EPS = 1.0E-7;
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();
    private static boolean busy;

    private ParticleSweep() {}

    public static boolean clear(CollisionGetter level, CollisionContext context, AABB box, Vec3 delta) {
        if (busy || !Double.isFinite(box.minX + box.minY + box.minZ + box.maxX + box.maxY + box.maxZ)
                || !Double.isFinite(delta.x + delta.y + delta.z)) return false;
        busy = true;
        try {
            return scan(level, context, box, delta);
        } finally {
            busy = false;
        }
    }

    private static boolean scan(CollisionGetter level, CollisionContext context, AABB box, Vec3 delta) {
        // Inline expandTowards to avoid a temporary AABB, including vanilla's epsilon.
        int x0 = low(box.minX, delta.x);
        int y0 = low(box.minY, delta.y);
        int z0 = low(box.minZ, delta.z);
        int x1 = high(box.maxX, delta.x);
        int y1 = high(box.maxY, delta.y);
        int z1 = high(box.maxZ, delta.z);
        if (!small(x0, x1) || !small(y0, y1) || !small(z0, z1)) return false;
        BlockGetter chunk = null;
        int cx = 0, cz = 0;
        for (int z = z0 - 1; z <= z1 + 1; z++) {
            int nz = z < z0 || z > z1 ? 1 : 0;
            for (int x = x0 - 1; x <= x1 + 1; x++) {
                int nxz = nz + (x < x0 || x > x1 ? 1 : 0);
                if (chunk == null || cx != x >> 4 || cz != z >> 4) {
                    cx = x >> 4;
                    cz = z >> 4;
                    chunk = level.getChunkForCollisions(cx, cz);
                    if (chunk == null) return false;
                }
                for (int y = y0 - 1; y <= y1 + 1; y++) {
                    int outside = nxz + (y < y0 || y > y1 ? 1 : 0);
                    // BlockCollisions skips corners, accepts moving pistons at edges
                    // and tests large collision shapes on the six outer faces.
                    if (outside == 3) continue;
                    var state = chunk.getBlockState(POS.set(x, y, z));
                    if (outside == 2) {
                        if (state.is(Blocks.MOVING_PISTON)) return false;
                    } else if (outside == 1) {
                        if (state.hasLargeCollisionShape()) return false;
                    } else {
                        if (!state.is(Blocks.AIR) && !state.is(Blocks.CAVE_AIR) && !state.is(Blocks.VOID_AIR)) return false;
                        if (!context.getCollisionShape(state, level, POS).isEmpty()) return false;
                    }
                }
            }
        }
        return true;
    }

    static int low(double min, double move) {
        return Mth.floor(min + Math.min(0, move) - EPS);
    }

    static int high(double max, double move) {
        return Mth.floor(max + Math.max(0, move) + EPS);
    }

    static boolean small(int lo, int hi) {
        return lo >= -30_000_000 && hi <= 30_000_000 && hi >= lo && hi - lo <= 1;
    }
}
