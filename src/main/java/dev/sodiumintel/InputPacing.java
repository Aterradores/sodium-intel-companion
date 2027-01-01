package dev.sodiumintel;

/**
 * Estimate how much of a GPU-bound frame can be spent before SDL samples input.
 * Times are monotonic nanoseconds. Require exactly one unambiguous submission
 * in each recent frame. A CPU-bound frame invalidates the entire history.
 */
public final class InputPacing {
    private static final long BASE_MAX_PARK = 21_000_000L;
    private static final long MAX_EXTRA = 2_000_000L;
    static final long MAX_PARK = BASE_MAX_PARK + MAX_EXTRA;
    private static final long MAX_FRAME = 75_000_000L;
    private static final long MIN_WAIT = 900_000L;
    private static final long MIN_PARK = 500_000L;
    // Above a typical terrain tick on the target CPU. Two CPU-heavy frames in a
    // row can include long run-queue delays even when the Vulkan call looks slow.
    private static final long CPU_GUARD = 12_000_000L;
    private static final int WARMUP = 6;

    private final long[] recent = new long[WARMUP];
    private int cursor;
    private long budget;
    private int consecutive;
    private boolean cpuHeavy;

    public void reset() {
        budget = 0;
        consecutive = cursor = 0;
        cpuHeavy = false;
    }

    /**
     * The last park displaced part of the measured Vulkan wait. Include it in the
     * estimate, but never feed an oversleep or a long GC pause back into it.
     */
    public long next(long frame, long wait, long previousPark, long sinceWait) {
        if (frame < 6_000_000L || frame > MAX_FRAME || wait < MIN_WAIT || wait > frame
                || previousPark < 0 || previousPark > MAX_PARK + 1_000_000L
                || previousPark > frame - wait || sinceWait < 0 || sinceWait > 2_000_000L) {
            reset();
            return 0;
        }
        long slack = previousPark + wait;
        long other = frame - slack;
        boolean pressured = other >= CPU_GUARD && other > slack;
        if (pressured && cpuHeavy) {
            reset();
            return 0;
        }
        cpuHeavy = pressured;
        // A short wait often coincides with a world tick. Keep its smaller budget
        // through the next few frames rather than predicting from an easy frame.
        recent[cursor] = slack;
        cursor = (cursor + 1) % WARMUP;
        long floor = slack;
        for (int i = 0; i < consecutive; i++) floor = Math.min(floor, recent[i]);
        long target = Math.min(BASE_MAX_PARK, Math.min(frame * 5 / 8, floor * 4 / 5 - 1_000_000L));
        // Move a little more of a sustained GPU wait ahead of input sampling.
        // Both margins must be positive. At most 11/16 of the frame is parked.
        long margin = Math.min(floor - 19_000_000L, frame - 24_000_000L);
        if (margin > 0) target += Math.min(MAX_EXTRA, margin / 4);
        if (target < MIN_PARK) {
            reset();
            return 0;
        }
        // Fall immediately, rise gradually. No spinning and no catch-up after a missed frame.
        budget = target < budget ? target : budget + (target - budget) / 4;
        if (consecutive < WARMUP) {
            consecutive++;
            return 0;
        }
        long remaining = budget - sinceWait;
        return remaining >= MIN_PARK ? remaining : 0;
    }
}
