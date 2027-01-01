package dev.sodiumintel;

import java.util.Locale;

/**
 * Opt-in pipeline creation diagnostics only. The engine and Iris retain exclusive
 * control of their cache arguments. Never borrow, persist or destroy a cache here.
 * Counts are cumulative across the JVM, including device recreation.
 */
public final class VulkanPipelineCacheBridge {
    private static final boolean DIAGNOSTICS = Boolean.getBoolean("sodiumintel.diagnostics");
    private static final Totals RENDER_PEARL = new Totals();
    private static final Totals GRAPHICS = new Totals();
    private static final Totals COMPUTE = new Totals();
    private static final Totals MIPMAP = new Totals();

    private VulkanPipelineCacheBridge() {
    }

    public static boolean diagnosticsEnabled() {
        return DIAGNOSTICS;
    }

    public static void recordRenderPearlCompile(long nanos) {
        if (DIAGNOSTICS) RENDER_PEARL.record(nanos);
    }

    public static void recordIrisGraphicsCompile(long nanos) {
        if (DIAGNOSTICS) GRAPHICS.record(nanos);
    }

    public static void recordIrisComputeCompile(long nanos) {
        if (DIAGNOSTICS) COMPUTE.record(nanos);
    }

    public static void recordIrisMipmapCompile(long nanos) {
        if (DIAGNOSTICS) MIPMAP.record(nanos);
    }

    public static void logDiagnostics() {
        if (!DIAGNOSTICS) return;
        // Each pair is coherent. The categories need not share a time boundary.
        Sample rp = RENDER_PEARL.snapshot();
        Sample graphics = GRAPHICS.snapshot();
        Sample compute = COMPUTE.snapshot();
        Sample mipmap = MIPMAP.snapshot();
        IntelCompanion.LOGGER.info(
                "SODIUMINTEL_PIPELINE_CACHE_DIAG scope=process persistence=off rp_calls={} rp_ms={} iris_gfx_calls={} iris_gfx_ms={} iris_compute_calls={} iris_compute_ms={} iris_mipmap_calls={} iris_mipmap_ms={}",
                rp.calls(), rp.millis(), graphics.calls(), graphics.millis(),
                compute.calls(), compute.millis(), mipmap.calls(), mipmap.millis());
    }

    static final class Totals {
        private long calls;
        private long nanos;

        synchronized void record(long elapsed) {
            if (elapsed < 0) return;
            calls++;
            nanos += elapsed;
        }

        synchronized Sample snapshot() {
            return new Sample(calls, nanos);
        }
    }

    record Sample(long calls, long nanos) {
        String millis() {
            return String.format(Locale.ROOT, "%.2f", nanos / 1_000_000.0);
        }
    }
}
