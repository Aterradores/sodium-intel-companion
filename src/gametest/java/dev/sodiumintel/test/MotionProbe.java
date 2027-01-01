package dev.sodiumintel.test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;

/**
 * Feed deterministic virtual mouse deltas inside the disposable GameTest only.
 * Never send events to the window system. Never sample or save a real input device.
 * Delivery occurs at the first poll after each deadline. Verify the path through
 * MouseHandler, player, world draw, submission and presentation in the same frame.
 */
final class MotionProbe {
    private static final long MIN_INTERVAL = 140_000_000L;
    private final long cutoff;
    private final int[] frames;
    private final long[] due, polls, delivered, turned, draw, submit, present;
    private final float[] before, after, camera;
    private long random = 620363;
    private long next, origin;
    private int count;
    private boolean pending;
    private boolean primed;

    MotionProbe(long window) {
        cutoff = window - 250_000_000L;
        int capacity = (int) (window / MIN_INTERVAL) + 1;
        frames = new int[capacity];
        due = new long[capacity];
        polls = new long[capacity];
        delivered = new long[capacity];
        turned = new long[capacity];
        draw = new long[capacity];
        submit = new long[capacity];
        present = new long[capacity];
        before = new float[capacity];
        after = new float[capacity];
        camera = new float[capacity];
        advance();
    }

    // A fixed schedule, independent of how many frames each version renders.
    private void advance() {
        random = (1_664_525L * random + 1_013_904_223L) & 0xffff_ffffL;
        next += MIN_INTERVAL + random % 77_000_000L;
    }

    private static int delta(int i) { return (i & 1) == 0 ? 12 : -12; }

    void polled(long first, long poll, int frame) {
        if (pending) throw new AssertionError("Previous motion still pending");
        if (primed && (next > cutoff || poll - first < next)) return;
        var mc = Minecraft.getInstance();
        var mouse = mc.mouseHandler;
        if (!mc.isWindowActive() || !mouse.isMouseGrabbed() || mc.gui.screen() != null || mc.player == null)
            throw new AssertionError("Inactive test input: focus=" + mc.isWindowActive() + " grabbed=" + mouse.isMouseGrabbed());
        long window = mc.getWindow().handle();
        if (!primed) {
            origin = first;
            // Clear MouseHandler's initial ignored motion, if any, with a zero delta.
            mouse.onMove(window, mouse.xpos(), mouse.ypos(), 0.0, 0.0);
            primed = true;
            if (poll - first < next) return;
        }
        if (count != 0 && next <= polls[count - 1]) throw new AssertionError("Overlapping motion deadlines");
        frames[count] = frame;
        before[count] = mc.player.getYRot();
        due[count] = next;
        polls[count] = poll - first;
        pending = true;
        delivered[count] = System.nanoTime() - first;
        mouse.onMove(window, mouse.xpos(), mouse.ypos(), delta(count), 0.0);
    }

    void turned() {
        if (!pending) return;
        if (turned[count] != 0) throw new AssertionError("Duplicate motion update");
        turned[count] = System.nanoTime() - origin;
        after[count] = Minecraft.getInstance().player.getYRot();
        float change = after[count] - before[count];
        if (!Float.isFinite(change) || change * delta(count) <= 0.01f)
            throw new AssertionError("Mouse delta not applied " + before[count] + " -> " + after[count]);
    }

    void drawing(float yaw) {
        if (!pending) return;
        if (turned[count] == 0 || draw[count] != 0) throw new AssertionError("Unexpected world draw order");
        draw[count] = System.nanoTime() - origin;
        camera[count] = yaw;
        if (!Float.isFinite(yaw) || Math.abs(yaw - after[count]) > 0.001f)
            throw new AssertionError("Unexpected camera orientation " + yaw + " vs " + after[count]);
    }

    void complete(int frame, long submitted, long presented) {
        if (!pending) return;
        submit[count] = submitted - origin;
        present[count] = presented - origin;
        if (frame != frames[count] || polls[count] < due[count] || delivered[count] < polls[count]
                || turned[count] < delivered[count] || draw[count] < turned[count]
                || submit[count] < draw[count] || present[count] < submit[count])
            throw new AssertionError("Inconsistent motion frame " + frame);
        count++;
        advance();
        pending = false;
    }

    void save(Path dir) throws IOException {
        if (count == 0 || pending || next <= cutoff) throw new AssertionError("Incomplete motion schedule");
        try (var out = Files.newBufferedWriter(dir.resolve("motion.csv"))) {
            out.write("frame,delta_x,due_ns,poll_ns,handler_ns,turned_ns,draw_ns,submit_ns,present_ns,prior_yaw,player_yaw,camera_yaw\n");
            for (int i = 0; i < count; ++i) {
                out.write(frames[i] + "," + delta(i) + "," + due[i] + "," + polls[i] + "," + delivered[i]
                        + "," + turned[i] + "," + draw[i] + "," + submit[i] + "," + present[i]
                        + "," + before[i] + "," + after[i] + "," + camera[i] + "\n");
            }
        }
        org.slf4j.LoggerFactory.getLogger("ANV").info("Motion events={} matched world draw and present", count);
    }
}
