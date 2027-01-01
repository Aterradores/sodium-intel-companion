package dev.sodiumintel;

/** Bounds the initial, per-direction scratch allocation without limiting mesh size. */
public final class MeshBufferPolicy {
    public static final int INITIAL_VERTEX_CAPACITY = 16_384;

    private MeshBufferPolicy() {
    }

    public static int initialVertexCapacity(int sodiumCapacity, boolean optimizedIntelVulkan) {
        if (!optimizedIntelVulkan) return sodiumCapacity;
        // Retain smaller upstream requests. Sodium's existing grow() handles larger meshes.
        return Math.min(sodiumCapacity, INITIAL_VERTEX_CAPACITY);
    }
}
