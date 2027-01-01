package dev.sodiumintel;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.TraversableBiForest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.TraversableForest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.TraversableTree;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

/** Local diagnostic, not packaged. No external dependencies beyond the test classpath.
 * These are CPU kernels. Only the actual client can tell us about overall CPU, pauses or FPS. */
public final class CpuKernels {
    private static final int N = 4096;
    private static final int[] xs = new int[N], zs = new int[N], ys = new int[N];
    private static final int[] chunkX = new int[N], chunkZ = new int[N];
    private static final String[] names = new String[16];
    private static final Object[] objects = new Object[16];
    private static volatile long blackhole;
    private static final com.sun.management.ThreadMXBean BEAN =
            (com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
    private static final int REPEATS = 9;

    static {
        var rng = new Random(120403);
        for (int n = 0; n < N; n++) {
            chunkX[n] = rng.nextInt(-17, 18);
            chunkZ[n] = rng.nextInt(-17, 18);
            xs[n] = rng.nextInt(19) - 11;
            zs[n] = rng.nextInt(19) - 7;
            ys[n] = rng.nextInt(24) - 11;
        }
        for (int n = 0; n < names.length; n++) {
            names[n] = n % 2 == 0 ? "Sampler" + n : "Transform" + n;
            objects[n] = new Object();
        }
    }

    private record Ring(int divisor, long factor) {
        Ring(int d) { this(d, ChunkIndexMath.multiplier(d)); }
        int classic(int x, int z) {
            return Math.floorMod(z, divisor) * divisor + Math.floorMod(x, divisor);
        }
        int compact(int x, int z) {
            if (factor == 0) return classic(x, z);
            return ChunkIndexMath.wrap(z, divisor, factor) * divisor + ChunkIndexMath.wrap(x, divisor, factor);
        }
    }

    private static long index(boolean fast, int count, int diameter) {
        long sum = 0;
        Ring ring = new Ring(diameter);
        if (fast) {
            for (int i = 0; i < count; i++) sum += ring.compact(chunkX[i & 4095], chunkZ[i & 4095]);
        } else {
            for (int i = 0; i < count; i++) sum += ring.classic(chunkX[i & 4095], chunkZ[i & 4095]);
        }
        return sum;
    }

    private static long forest(boolean fast, int count, int sections) {
        long sum = 0;
        for (int i = 0; i < count; i++) {
            TraversableForest<TraversableTree> tree = fast
                    ? new CompactFallbackForest(-11, -11, -7, 128)
                    : new TraversableBiForest(-11, -11, -7, 128);
            for (int a = 0; a < sections; a++) {
                int k = (i + a) & (N - 1);
                tree.add(xs[k], ys[k], zs[k]);
            }
            tree.prepareForTraversal();
            for (int a = 0; a < sections; a++) {
                int k = (i + a * 2) & (N - 1);
                sum += tree.getPresence(xs[k], ys[k], zs[k]);
            }
        }
        return sum;
    }

    private static long resources(boolean fast, int count, int entries) {
        long sum = 0;
        for (int i = 0; i < count; i++) {
            Map<String,Object> map = fast ? new Object2ObjectOpenHashMap<>(8) : new HashMap<>();
            for (int draw = 0; draw < 9; draw++) {
                map.clear();
                for (int j = 0; j < entries; j++) map.put(names[j], objects[(draw+j)&15]);
                for (int j = 0; j < entries+1; j++) {
                    if (map.get(names[j]) == objects[(draw+j)&15]) sum++;
                }
            }
        }
        return sum;
    }

    private static volatile List<Object> lastViews;

    private static long colorViews(boolean fast, int count, int entries) {
        var map = new Int2ObjectOpenHashMap<Supplier<Object>>();
        int[] draw = new int[entries];
        for (int i = 0; i < entries; i++) {
            int id = i;
            draw[i] = i;
            map.put(id, () -> objects[id]);
        }
        long sum = 0;
        for (int n = 0; n < count; n++) {
            List<Object> list = fast ? AttachmentViews.snapshot(draw, map) :
                Arrays.stream(draw).mapToObj(id -> Objects.requireNonNull(map.get(id), "missing attachment " + id).get()).toList();
            lastViews = list;
            if (list.getLast() == objects[entries - 1]) sum++;
        }
        return sum;
    }

    private interface Kernel { long run(boolean fast, int count, int param); }

    private static void compare(String name, Kernel kernel, int count, int param) {
        double[][] elapsed = new double[2][REPEATS], allocated = new double[2][REPEATS];
        for (int r = -6; r < REPEATS; r++) {
            long ref = Long.MIN_VALUE;
            for (int x = 0; x < 2; x++) {
                int side = (x + r) & 1;
                long heap = BEAN.getCurrentThreadAllocatedBytes(), time = System.nanoTime();
                long result = kernel.run(side == 1, count, param);
                long wall = System.nanoTime() - time, bytes = BEAN.getCurrentThreadAllocatedBytes() - heap;
                if (x == 0) ref = result;
                else if (result != ref) throw new AssertionError(name + " result mismatch");
                blackhole = result;
                if (r >= 0) {
                    elapsed[side][r] = (double)wall/count;
                    allocated[side][r] = (double)bytes/count;
                }
            }
        }
        for (var a : elapsed) Arrays.sort(a);
        for (var a : allocated) Arrays.sort(a);
        int k = REPEATS/2;
        System.out.printf(java.util.Locale.ROOT,"KERNEL %s %d n=%d ns/op %.2f -> %.2f B/op %.1f -> %.1f%n",
                name,param,count,elapsed[0][k],elapsed[1][k],allocated[0][k],allocated[1][k]);
    }

    public static void main(String[] args) {
        for (int d : new int[]{23,31,71}) compare("chunk-index",CpuKernels::index, 1_500_000, d);
        for (int n : new int[]{180, 700}) compare("visibility",CpuKernels::forest, 1200, n);
        for (int n : new int[]{1,3,8}) compare("color-views",CpuKernels::colorViews, 100000, n);
        // Rejected pilot P4 retained only as a microbenchmark for reproducibility.
        for (int n : new int[]{3,6,9,12}) compare("draw-table-9x",CpuKernels::resources, 16000, n);
    }
}
