package dev.sodiumintel;

/** Capacity required by the complete region addressed by a section-time write. */
public final class MeshTimeBufferPolicy {
    // Sodium 0.9.3/0.9.4: 256 sections per region, one four-byte time per section.
    public static final int BYTES_PER_REGION = 256 * Integer.BYTES;

    private MeshTimeBufferPolicy() {
    }

    public static long correctedCapacity(long sodiumCapacity, int regionIndex) {
        if (sodiumCapacity < 0 || regionIndex < 0) {
            throw new IllegalArgumentException("Negative section-time capacity or region index");
        }
        // Cast before addition: Integer.MAX_VALUE is still a valid nonnegative index.
        long requiredBytes = ((long) regionIndex + 1L) * BYTES_PER_REGION;
        return Math.max(sodiumCapacity, requiredBytes);
    }
}
