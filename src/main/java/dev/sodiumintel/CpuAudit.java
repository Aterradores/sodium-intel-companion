package dev.sodiumintel;

import net.minecraft.world.phys.Vec3;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.LongAdder;

/** Counters for explicitly instrumented client runs only. Chunk lookups may happen on worker threads. */
public final class CpuAudit {
    public static final boolean ENABLED = Boolean.getBoolean("sodiumintel.auditCpu");
    private static long checks, errors, passes, views, labels, maxTexels;

    // Visibility checks can also run on Sodium's asynchronous culling worker.
    private static final LongAdder forests = new LongAdder(), expanded = new LongAdder();
    private static final LongAdder hierarchies = new LongAdder();
    private static final LongAdder presences = new LongAdder(), visibilityErrors = new LongAdder();

    private static final LongAdder indexChecks = new LongAdder();
    private static final LongAdder indexErrors = new LongAdder();

    public static int checkIndex(int fast, int slow) {
        indexChecks.increment();
        if (fast != slow) indexErrors.increment();
        return slow;
    }

    private static long layouts, storageQueries;
    public static void checkLayout(boolean same) { layouts++; if (!same) errors++; }
    public static void checkStorage(boolean same) { storageQueries++; if (!same) errors++; }

    private static long colorSnapshots, colorBindings, colorPairs, colorEmpty;
    public static void colorSnapshot(int size) {
        colorSnapshots++;
        colorBindings += size;
        if (size == 2) colorPairs++;
        if (size == 0) colorEmpty++;
    }

    private CpuAudit() {}

    // Single writer on the render thread. Count actual deferrals separately from pressure.
    private static long runtimeElevated, runtimeCritical, runtimeDeferrals;
    public static void runtimeFrame(boolean elevated, boolean critical) {
        if (elevated) runtimeElevated++;
        if (critical) runtimeCritical++;
    }
    public static void runtimeDeferral() { runtimeDeferrals++; }

    private static long passKeys, textures;
    public static void checkPassKey(boolean same) { passKeys++; if (!same) errors++; }
    public static void checkTexture(boolean same) { textures++; if (!same) errors++; }

    private static long sweepChecks;
    public static Vec3 checkSweep(Vec3 delta, Vec3 vanilla) {
        sweepChecks++;
        if (!delta.equals(vanilla)) errors++;
        return vanilla;
    }

    static void forestCreated() { forests.increment(); }
    static void forestExpanded() { expanded.increment(); }
    static void checkHierarchy(boolean same) {
        hierarchies.increment();
        if (!same) {
            visibilityErrors.increment();
            throw new IllegalStateException("Visibility hierarchy differs from Sodium");
        }
    }

    static int checkPresence(int compact, int expected) {
        presences.increment();
        if (compact != expected) visibilityErrors.increment();
        return expected;
    }

    public static Object checkAmbient(Object fast, Object vanilla) {
        checks++;
        if (!Objects.equals(fast, vanilla)) errors++;
        return vanilla;
    }

    public static void checkView(Map<?, ?> cached, Map<?, ?> fresh) {
        views++;
        if (!cached.equals(fresh) || !java.util.Arrays.equals(cached.keySet().toArray(), fresh.keySet().toArray())) errors++;
    }

    public static void checkLabel(String cached, String fresh) {
        labels++;
        if (!cached.equals(fresh)) errors++;
    }

    public static Object2LongOpenHashMap<?> texelPass() {
        passes++;
        return new Object2LongOpenHashMap<Object>(1) {
            @Override public void clear() {
                maxTexels = Math.max(maxTexels, size());
                super.clear();
            }
        };
    }

    public static void report() {
        if (ENABLED) IntelCompanion.LOGGER.info("SODIUMINTEL_ATTACHMENT_DIAG pairs={} empty={}", colorPairs, colorEmpty);
        if (ENABLED) IntelCompanion.LOGGER.info(
                "SODIUMINTEL_CPU_AUDIT ambient_checks={} mismatches={} texel_passes={} texel_peak={} views={} labels={} forests={} expanded={} presence_checks={} hierarchy_checks={} "
                        + "chunk_checks={} layouts={} storage={} color_snapshots={} color_bindings={} sweep_checks={} pass_key_checks={} texture_checks={} "
                        + "runtime_elevated={} runtime_critical={} runtime_deferrals={}",
                checks, errors + indexErrors.sum() + visibilityErrors.sum(), passes, maxTexels, views, labels,
                forests.sum(), expanded.sum(), presences.sum(), hierarchies.sum(),
                indexChecks.sum(), layouts, storageQueries, colorSnapshots, colorBindings, sweepChecks, passKeys, textures,
                runtimeElevated, runtimeCritical, runtimeDeferrals);
    }
}
