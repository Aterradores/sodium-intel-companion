package dev.sodiumintel.runtime;

import dev.sodiumintel.CpuAudit;

/** Render-thread policy. No provider types appear on the normal client path. */
public final class FrameBudget {
    public static final FrameBudget CLIENT = new FrameBudget();
    static final int ELEVATED = 1, CRITICAL = 2, RECENT_GC = 4;
    private static final long REFRESH_INTERVAL_NS = 2_000_000_000L;

    interface Source {
        int sample(long nowNs);
    }

    private volatile Source source;
    private int pressure;
    private boolean refreshPending;
    private boolean mixedPacing;

    FrameBudget() {}

    void attach(Source source) {
        this.source = source;
    }

    public void beginFrame() {
        Source active = source;
        if (active == null) return;
        pressure = active.sample(System.nanoTime());
        mixedPacing = (pressure & (CRITICAL | RECENT_GC)) == 0;
        if (CpuAudit.ENABLED) CpuAudit.runtimeFrame((pressure & ELEVATED) != 0, (pressure & CRITICAL) != 0);
    }

    /** False until a provider has supplied a usable sample. No second read of the SPI. */
    public boolean allowsMixedPacing() { return mixedPacing; }

    /** Only the periodic display-mode probe can wait. Never delay initialization or a pending probe. */
    public boolean refreshDue(long nowNs, long lastCheckNs) {
        if (lastCheckNs == 0) return true;
        if (nowNs - lastCheckNs < REFRESH_INTERVAL_NS) return false;
        if (pressure != 0 && !refreshPending) {
            refreshPending = true;
            if (CpuAudit.ENABLED) CpuAudit.runtimeDeferral();
            return false;
        }
        refreshPending = false;
        return true;
    }
}
