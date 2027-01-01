package dev.sodiumintel;

/** Opt-in upper bound of two frames per display refresh. No catch-up, spinning or timers. */
final class GpuBudget {
    private GpuBudget() {}

    static long period(float hz) {
        if (!Float.isFinite(hz) || hz < 24 || hz > 1000) return 0;
        return Math.round(500_000_000.0 / hz);
    }

    static long remaining(long period, long lastSample, long now) {
        long elapsed = now - lastSample;
        if (period <= 0 || lastSample == 0 || elapsed <= 0) return 0;
        long left = period - elapsed;
        return left >= 100_000L ? left : 0;
    }
}
