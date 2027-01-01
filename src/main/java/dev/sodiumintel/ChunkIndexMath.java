package dev.sodiumintel;

/** Exact signed floor-mod for a fixed, positive chunk ring diameter. */
public final class ChunkIndexMath {
    private ChunkIndexMath() {}

    /** Zero is reserved for native handling. For d >= 2, 0 < m < 2^64/d. */
    public static long multiplier(int diameter) {
        return diameter < 2 ? 0 : Long.divideUnsigned(-1L, diameter);
    }

    /**
     * m is the strictly lower reciprocal. For negative x, x*m/2^64 is
     * just above x/d. For nonnegative x use (x+1)*m, just below (x+1)/d.
     * In either case the adjustment is at most 2^-33, smaller than 1/d.
     * The signed high word thus yields exactly floor(x/d), including at
     * multiples of d. The final remainder fits in an int even at MIN_VALUE.
     */
    public static int wrap(int x, int diameter, long multiplier) {
        long adjusted = (long) x + (~x >>> 31);
        int quotient = (int) Math.multiplyHigh(adjusted, multiplier);
        return x - quotient * diameter;
    }
}
