package dev.sodiumintel;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;

import java.util.concurrent.TimeUnit;

/** Opt-in render-thread counters, never a source of performance results themselves. */
public final class UniformBindingDiagnostics {
    public static final boolean ENABLED = Boolean.getBoolean("sodiumintel.diagnostics");
    public static long attempts;
    public static long suppressed;
    public static long draws;
    public static long zeroDraws;
    private static long nextLog;

    static {
        if (ENABLED) {
            nextLog = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            ClientLifecycleEvents.CLIENT_STOPPING.register(client -> logSnapshot());
        }
    }

    private UniformBindingDiagnostics() {
    }

    public static void noteBinding(boolean skipped) {
        attempts++;
        if (skipped) suppressed++;
        if ((attempts & 255L) == 0) maybeLog();
    }

    public static void noteDraw(int count, int instances) {
        draws++;
        if (count == 0 || instances == 0) zeroDraws++;
        if ((draws & 255L) == 0) maybeLog();
    }

    private static void maybeLog() {
        long now = System.nanoTime();
        if (now >= nextLog) {
            logSnapshot();
            nextLog = now + TimeUnit.SECONDS.toNanos(5);
        }
    }

    public static Snapshot snapshot() {
        return new Snapshot(attempts, suppressed, draws, zeroDraws);
    }

    public static void logSnapshot() {
        if (!ENABLED) return;
        IntelCompanion.LOGGER.info("SODIUMINTEL_DIAGNOSTICS uniform_attempts={} uniform_suppressed={} draws={} zero_draws={}",
                attempts, suppressed, draws, zeroDraws);
    }

    public record Snapshot(long attempts, long suppressed, long draws, long zeroDraws) {
    }
}
