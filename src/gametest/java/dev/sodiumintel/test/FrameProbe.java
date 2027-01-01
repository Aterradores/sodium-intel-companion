package dev.sodiumintel.test;

import java.io.IOException;
import dev.sodiumintel.AnvFramePacer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Client-side markers only. They neither poll a fence nor timestamp the monitor.
 * Keep the arrays off the allocation path during recording, including in control runs.
 */
public final class FrameProbe {
    // The exact same probe also runs without Companion and against earlier JARs.
    private static final boolean PACER = FabricLoader.getInstance().isModLoaded("sodium_intel")
            && FrameProbe.class.getClassLoader().getResource("dev/sodiumintel/AnvFramePacer$Totals.class") != null;
    private static final boolean ECO = PACER
            && FrameProbe.class.getClassLoader().getResource("dev/sodiumintel/GpuBudget.class") != null;
    private static long delayedFrames, delayedNanos, ecoFrames;
    private static final boolean SWEEP = Boolean.getBoolean("sodiumintel.anv_sweep");
    private static final long PERIOD = 8_000_000_000L;
    private static float minYaw, maxYaw;
    // Retain the original allocation through 80 s. For longer recordings
    // reserve 800 frames per second up front. Never grow or wrap mid-sample.
    private static final int SIZE = Math.max(65536, AnvBench.SECONDS * 800);
    private static final long[] intervals = new long[SIZE];
    private static final long[] eventsToPresent = new long[SIZE];
    private static final long[] eventsToSubmit = new long[SIZE];
    private static final long[] queuedAfterPoll = new long[SIZE];
    private static final long[] completedAfterPoll = new long[SIZE];
    private static final long[] waits = new long[SIZE];
    private static final long[] present = new long[SIZE];
    private static final long[] acquire = new long[SIZE];
    private static final long[] beforeEvents = new long[SIZE];

    private static long eventTime, submitTime, presentTime, presentStart, acquireStart, acquireTime;
    private static long waitStart, waitTime;
    private static long first, last;
    private static int count;
    private static volatile boolean recording;
    private static AllocationProbe allocations;
    private static long window;
    private static MotionProbe motion;

    private FrameProbe() {}

    public static void polled() {
        if (!recording) return;
        eventTime = System.nanoTime();
        if (motion != null && first != 0) motion.polled(first, eventTime, count + 1);
        if (SWEEP && first != 0) {
            // The trajectory is a function of wall time, independent of the client's FPS.
            double phase = ((eventTime - first) % PERIOD) * (2.0 * Math.PI / PERIOD);
            float yaw = (float) (32.0 * Math.sin(phase));
            aim(yaw, (float) (9.0 + 6.0 * Math.sin(2.0 * phase)));
            minYaw = Math.min(minYaw, yaw);
            maxYaw = Math.max(maxYaw, yaw);
        }
    }

    public static void turned() {
        if (recording && motion != null) motion.turned();
    }

    public static void drawing(float yaw) {
        if (recording && motion != null) motion.drawing(yaw);
    }

    private static void aim(float yaw, float pitch) {
        var player = Minecraft.getInstance().player;
        player.setYRot(yaw);
        player.setXRot(pitch);
        player.yRotO = yaw;
        player.xRotO = pitch;
    }

    public static void acquiring() {
        if (recording) acquireStart = System.nanoTime();
    }

    public static void acquired() {
        if (recording) acquireTime = System.nanoTime() - acquireStart;
    }

    public static void submitting() {
        if (recording) submitTime = System.nanoTime();
    }

    private static Object lastEncoder, encoder;
    private static long queueTime, queueIndex, lastIndex, lastPoll;
    private static int submissions;

    public static void queued(Object source, long index) {
        if (!recording || motion == null || first == 0 || submitTime <= last) return;
        queueTime = System.nanoTime();
        encoder = source;
        queueIndex = index;
        submissions++;
    }

    // In 26.3 the submit of N+1 waits for N. Mark only a verified previous
    // submission on this very encoder. This is a CPU upper bound on completion.
    public static void acknowledged(Object source, long completed) {
        if (recording && motion != null && count > 0 && submissions == 1
                && source == encoder && source == lastEncoder && completed >= lastIndex
                && queueIndex == lastIndex + 1) {
            completedAfterPoll[count - 1] = System.nanoTime() - lastPoll;
        }
    }

    public static void waiting() {
        if (recording) waitStart = System.nanoTime();
    }

    public static void waited() {
        if (recording) waitTime += System.nanoTime() - waitStart;
    }

    public static void presenting() {
        if (recording) presentStart = System.nanoTime();
    }

    public static void presented() {
        if (recording) presentTime = System.nanoTime();
    }

    static void start(int seconds) {
        allocations = AllocationProbe.open();
        count = 0;
        minYaw = maxYaw = 0;
        first = last = 0;
        window = seconds * 1_000_000_000L;
        motion = Boolean.getBoolean("sodiumintel.anv_motion") ? new MotionProbe(window) : null;
        if (motion != null && SWEEP) throw new IllegalArgumentException("Choose either motion or sweep");
        submissions = 0;
        lastEncoder = encoder = null;
        recording = true;
    }

    static boolean recording() { return recording; }

    public static void frame() {
        if (!recording) return;
        if (first == 0 && allocations != null) allocations.start();
        long now = System.nanoTime();
        if (first == 0) {
            first = now;
            if (ECO) ecoFrames = AnvFramePacer.ecoFrames();
            if (PACER) {
                var totals = AnvFramePacer.totals();
                delayedFrames = totals.frames();
                delayedNanos = totals.nanos();
            }
        } else {
            if (count == SIZE) throw new AssertionError("Too many frames for the preallocated sample");
            intervals[count] = now - last;
            if (eventTime > last && submitTime >= eventTime && presentStart >= submitTime && presentTime >= presentStart) {
                eventsToPresent[count] = presentTime - eventTime;
                eventsToSubmit[count] = submitTime - eventTime;
                present[count] = presentTime - presentStart;
                beforeEvents[count] = eventTime - last;
            } else {
                eventsToPresent[count] = eventsToSubmit[count] = present[count] = beforeEvents[count] = -1;
            }
            waits[count] = waitTime;
            acquire[count] = acquireTime;
            if (motion != null) {
                if (submissions != 1 || queueTime < submitTime || queueTime > presentStart)
                    throw new AssertionError("Ambiguous Vulkan submission");
                queuedAfterPoll[count] = queueTime - eventTime;
                completedAfterPoll[count] = -1;
                lastPoll = eventTime;
                lastIndex = queueIndex;
                lastEncoder = encoder;
                submissions = 0;
                motion.complete(count + 1, submitTime, presentTime);
            }
            count++;
        }
        last = now;
        waitTime = acquireTime = 0;
        if (now - first >= window) {
            if (allocations != null) allocations.finish();
            AnvBench.changingBlocks = false;
            if (ECO) ecoFrames = AnvFramePacer.ecoFrames() - ecoFrames;
            if (PACER) {
                var totals = AnvFramePacer.totals();
                delayedFrames = totals.frames() - delayedFrames;
                delayedNanos = totals.nanos() - delayedNanos;
            }
            if (SWEEP || motion != null) aim(0, 9);
            recording = false;
            lastEncoder = encoder = null;
        }
    }

    static void save(Path dir) throws IOException {
        if (recording || count == 0 || last - first < window) throw new AssertionError("Incomplete sample");
        if (allocations != null) allocations.write(dir);
        if (ECO) {
            if (ecoFrames < 0 || ecoFrames + delayedFrames > count
                    || (ecoFrames > 0 && (AnvBench.CAP < 260 || Boolean.getBoolean("sodiumintel.anv_vsync"))))
                throw new AssertionError("Invalid GPU eco counters");
            Files.writeString(dir.resolve("eco.csv"), "eco_frames\n" + ecoFrames + "\n");
        }
        if (motion != null) {
            motion.save(dir);
            try (var out = Files.newBufferedWriter(dir.resolve("queue.csv"))) {
                out.write("frame,poll_to_queue_ns,poll_to_completion_bound_ns\n");
                for (int i = 0; i < count; i++) {
                    out.write((i + 1) + "," + queuedAfterPoll[i] + "," + completedAfterPoll[i] + "\n");
                }
            }
        }
        if (PACER) {
            if (delayedFrames < 0 || delayedFrames > count || delayedNanos < 0 || delayedNanos > last - first)
                throw new AssertionError("Invalid input timing counters");
            if (delayedFrames > 0 && (AnvBench.CAP < 260 || Boolean.getBoolean("sodiumintel.anv_vsync")))
                throw new AssertionError("Input delay while capped");
            Files.writeString(dir.resolve("pacing.csv"), "frames_parked,park_ns\n" + delayedFrames + "," + delayedNanos + "\n");
        }
        if (SWEEP) {
            if (window >= PERIOD && (minYaw > -31.9f || maxYaw < 31.9f)) throw new AssertionError("Incomplete camera sweep");
            org.slf4j.LoggerFactory.getLogger("ANV").info("Sweep yaw=[{}, {}], period={} ns", minYaw, maxYaw, PERIOD);
        }
        org.slf4j.LoggerFactory.getLogger("ANV").info("END frames={} elapsed={} ns first={} last={}",
                count, last - first, first, last);
        try (var out = Files.newBufferedWriter(dir.resolve("frames.csv"));
             var timing = Files.newBufferedWriter(dir.resolve("timing.csv"))) {
            out.write("frame_ns\n");
            timing.write("frame_ns,poll_to_present_ns,poll_to_submit_ns,wait_ns,acquire_ns,present_ns,before_poll_ns\n");
            for (int i = 0; i < count; ++i) {
                out.write(intervals[i] + "\n");
                timing.write(intervals[i] + "," + eventsToPresent[i] + "," + eventsToSubmit[i] + ","
                        + waits[i] + "," + acquire[i] + "," + present[i] + "," + beforeEvents[i] + "\n");
            }
        }
    }
}
