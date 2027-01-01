package dev.sodiumintel;

/**
 * Small, independent allowance for frames with both CPU work and a recurring GPU wait.
 * One instance on the render thread. The caller combines allowances using max, never sum.
 */
final class MixedInputPacing {
    private static final long RESERVE = 2_500_000L;
    static final long LIMIT = 5_000_000L;
    private static final long RISE = 1_000_000L;
    private static final long STRONG = 7_000_000L;
    private final boolean responsive;

    MixedInputPacing(boolean responsive) {
        this.responsive = responsive;
    }
    private long older, last, budget;

    void reset() {
        older = last = budget = 0;
    }

    long next(boolean allowed, long frame, long wait, long previousPark, long sinceWait) {
        // A single frame with no real blocking wait or a late wake-up invalidates the window.
        if (!allowed || frame < 12_000_000L || frame > 36_000_000L
                || wait < 1_500_000L || wait > frame
                || previousPark < 0 || previousPark > InputPacing.MAX_PARK + 1_000_000L
                || previousPark > frame - wait || sinceWait < 0 || sinceWait > 2_000_000L) {
            reset();
            return 0;
        }
        long slack = wait + previousPark;
        long work = frame - slack;
        if (work > (responsive ? 25_000_000L : 20_000_000L) || slack < 4_000_000L) {
            reset();
            return 0;
        }

        long floor = Math.min(slack, Math.min(last, older));
        older = last;
        last = slack;
        if (floor == 0) return 0;
        // Recover sooner after a bubble only on three strong samples. A rising
        // CPU cost or short *actual* wait cuts the extra allowance immediately.
        boolean strong = responsive && floor >= STRONG && wait >= 3_000_000L;
        boolean busy = work > 20_000_000L;
        if (busy && !strong) {
            reset();
            return 0;
        }
        long cap = busy ? 2_000_000L : strong ? 6_500_000L : LIMIT;
        long target = Math.min(Math.min(frame / 4, cap), (floor - RESERVE) * 2 / 3);
        long rise = strong && !busy ? 2 * RISE : RISE;
        budget = Math.min(target, budget + rise);
        long remaining = budget - sinceWait;
        return remaining >= 500_000L ? remaining : 0;
    }
}
