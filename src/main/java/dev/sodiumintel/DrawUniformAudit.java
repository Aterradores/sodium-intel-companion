package dev.sodiumintel;

import java.nio.ByteBuffer;


/** Optional comparison only. The render thread invokes the stock writer after the fast path. */
public final class DrawUniformAudit {
    public static final boolean ENABLED = Boolean.getBoolean("sodiumintel.auditUniforms");
    private static long draws, setters, empty, checked, mismatches;
    private static byte[] expected = new byte[0];
    private static int length = -1;

    private DrawUniformAudit() {}

    private static byte[] before = new byte[0];

    public static void start(ByteBuffer view) {
        if (before.length < view.remaining()) before = new byte[view.remaining()];
        view.get(before, 0, view.remaining());
    }

    public static void snapshot(int mask, ByteBuffer view) {
        if (length >= 0) throw new IllegalStateException("Nested Iris uniform verification");
        draws++;
        setters += Integer.bitCount(mask);
        if (mask == 0) empty++;
        length = view.remaining();
        if (expected.length < length) expected = new byte[length];
        view.get(expected, 0, length);
        view.rewind().put(before, 0, length);
    }

    public static boolean pending() { return length >= 0; }

    public static void check(ByteBuffer view) {
        int bytes = length;
        length = -1;
        checked++;
        if (view.remaining() != bytes || view.mismatch(ByteBuffer.wrap(expected, 0, bytes)) != -1) {
            mismatches++;
            throw new IllegalStateException("Iris uniform bytes differ from original writer");
        }
    }

    public static void report() {
        if (ENABLED) IntelCompanion.LOGGER.info(
                "SODIUMINTEL_DRAW_AUDIT draws={} empty={} original_setters={} selected_setters={} skipped={} checked={} mismatches={}",
                draws, empty, draws * 8, setters, draws * 8 - setters, checked, mismatches);
    }
}
