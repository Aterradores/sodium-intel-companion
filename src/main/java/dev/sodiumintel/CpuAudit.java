package dev.sodiumintel;

import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;

import java.util.Map;
import java.util.Objects;

/** Counters for explicitly instrumented client runs only. Chunk lookups may happen on worker threads. */
public final class CpuAudit {
    public static final boolean ENABLED = Boolean.getBoolean("sodiumintel.auditCpu");
    private static long checks, errors, passes, views, labels, maxTexels;

    private static long forests, expanded, presences;

    private static final java.util.concurrent.atomic.LongAdder indexChecks = new java.util.concurrent.atomic.LongAdder();
    private static final java.util.concurrent.atomic.LongAdder indexErrors = new java.util.concurrent.atomic.LongAdder();

    public static int checkIndex(int fast, int slow) {
        indexChecks.increment();
        if (fast != slow) indexErrors.increment();
        return slow;
    }

    private static long layouts, storageQueries;
    public static void checkLayout(boolean same) { layouts++; if (!same) errors++; }
    public static void checkStorage(boolean same) { storageQueries++; if (!same) errors++; }

    private static long colorSnapshots, colorBindings;
    public static void colorSnapshot(int size) { colorSnapshots++; colorBindings += size; }

    private CpuAudit() {}

    static void forestCreated() { forests++; }
    static void forestExpanded() { expanded++; }
    static int checkPresence(int compact, int expected) {
        presences++;
        if (compact != expected) errors++;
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
        if (ENABLED) IntelCompanion.LOGGER.info(
                "SODIUMINTEL_CPU_AUDIT ambient_checks={} mismatches={} texel_passes={} texel_peak={} views={} labels={} forests={} expanded={} presence_checks={} "
                        + "chunk_checks={} layouts={} storage={} color_snapshots={} color_bindings={}",
                checks, errors + indexErrors.sum(), passes, maxTexels, views, labels, forests, expanded, presences,
                indexChecks.sum(), layouts, storageQueries, colorSnapshots, colorBindings);
    }
}
