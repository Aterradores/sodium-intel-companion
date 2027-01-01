package dev.sodiumintel;

/** Limit only speculative growth. Keep the upstream floor and never split a request. */
public final class ArenaGrowthPolicy {
    private ArenaGrowthPolicy() {}
    public static long choose(long offered, long minimum) {
        if (minimum <= 0 || minimum > (192L << 20)) return offered;
        return Math.min(offered, 256L << 20);
    }
}
