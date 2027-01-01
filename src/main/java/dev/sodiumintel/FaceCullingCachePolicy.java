package dev.sodiumintel;

/** Equivalence classes of camera positions for Sodium's three-block face margin. */
public final class FaceCullingCachePolicy {
    private FaceCullingCachePolicy() {
    }

    public static long axisKey(int cameraBlock, int regionChunk, int sectionCount) {
        if (sectionCount <= 0) throw new IllegalArgumentException("Empty render region");
        // POS faces are enabled at camera >= chunkMin - 2; NEG faces at camera < chunkMax + 3.
        // Long arithmetic also keeps these thresholds correct at the limits of an integer camera.
        long positive = Math.floorDiv((long) cameraBlock + 2, 16) - regionChunk;
        long negative = Math.floorDiv((long) cameraBlock - 3, 16) - regionChunk;
        // POS includes section k when k <= positive; NEG when k >= negative. Their
        // canonical saturation ranges differ at the two ends of the region.
        int clampedPositive = (int) Math.clamp(positive, -1L, (long) sectionCount - 1);
        int clampedNegative = (int) Math.clamp(negative, 0L, (long) sectionCount);
        // Positions outside the region share a key when every section has the same face mask.
        return ((clampedPositive + 1L) << 32) | ((clampedNegative + 1L) & 0xFFFFFFFFL);
    }
}
