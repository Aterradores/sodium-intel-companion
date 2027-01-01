package dev.sodiumintel;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.sodiumintel.runtime.FrameBudget;
import net.minecraft.client.Minecraft;

import static dev.sodiumintel.DriverPlan.Feature.ANV_INPUT_PACING;
import static dev.sodiumintel.DriverPlan.Feature.ANV_GPU_ECO;

/** One render loop. Never creates a fence, changes its timeout, or polls Vulkan for progress. */
public final class AnvFramePacer {
    private static final InputPacing POLICY = new InputPacing();
    private static final MixedInputPacing MIXED = new MixedInputPacing(
            !Boolean.getBoolean("sodiumintel.disable_responsive_pacing"));
    private static final boolean ALLOW_MIXED = !Boolean.getBoolean("sodiumintel.disable_mixed_pacing");
    private static final boolean TRACE = Boolean.getBoolean("sodiumintel.anv_trace");
    private static boolean logged, ecoLogged;
    private static long ecoFrames, lastSample, period, lastRefreshCheck;
    private static long lastPollStart, previousPark, waitDuration, waitEnd;
    private static int submits;
    private static long delayedFrames, delayedNanos, mixedFrames;

    /** Lifetime totals on the render thread. Reading status in chat resets the predictor only. */
    public record Totals(long frames, long nanos) {
        public long meanMicros() { return frames == 0 ? 0 : nanos / frames / 1000; }
    }

    public static Totals totals() { return new Totals(delayedFrames, delayedNanos); }

    public static long mixedFrames() { return mixedFrames; }

    public static long ecoFrames() { return ecoFrames; }

    private AnvFramePacer() {}

    public static void submitted(long start, long end) {
        if (RenderSystem.isOnRenderThread() && lastPollStart != 0) {
            submits++;
            waitDuration = end - start;
            waitEnd = end;
        }
    }

    public static void beforeEvents(Minecraft client) {
        FrameBudget.CLIENT.beginFrame();
        boolean adaptive = IntelHardware.cachedIntelVulkan(ANV_INPUT_PACING);
        boolean eco = IntelHardware.cachedIntelVulkan(ANV_GPU_ECO);
        if ((!adaptive && !eco) || client.level == null || client.player == null
                || client.isPaused() || client.gui.screen() != null || client.gui.overlay() != null
                || client.options.enableVsync().get() || client.gameRenderer.gameRenderState().framerateLimit < 260
                || Thread.currentThread().isInterrupted()) {
            reset();
            return;
        }
        long now = System.nanoTime();
        if (eco && FrameBudget.CLIENT.refreshDue(now, lastRefreshCheck)) {
            var mode = client.getWindow().getActiveVideoMode();
            period = GpuBudget.period(mode == null ? 0 : mode.getRefreshRate());
            lastRefreshCheck = now;
            now = System.nanoTime();
        }
        long delay = 0;
        boolean assisted = false;
        if (submits != 1 || lastPollStart == 0) {
            resetHistory();
        } else {
            long frame = now - lastPollStart;
            long sinceWait = now - waitEnd;
            delay = POLICY.next(frame, waitDuration, previousPark, sinceWait);
            if (ALLOW_MIXED) {
                long mixed = MIXED.next(FrameBudget.CLIENT.allowsMixedPacing() && !eco,
                        frame, waitDuration, previousPark, sinceWait);
                assisted = mixed > delay;
                delay = Math.max(delay, mixed);
            }
        }
        // Use a single wake-up. A frame limited by the display target is not
        // evidence of Vulkan slack and must never train the next prediction.
        long saving = eco ? GpuBudget.remaining(period, lastSample, now) : 0;
        boolean capped = saving > delay;
        if (capped) {
            resetHistory();
            delay = saving;
        }
        submits = 0;
        lastPollStart = adaptive && !capped ? now : 0;
        lastSample = now;
        previousPark = 0;
        if (delay == 0) return;
        // A single interruptible sleep. Leave LockSupport permits for Minecraft's
        // task queue. The original SDL, tick, submit, wait and present order is intact.
        try {
            Thread.sleep(delay / 1_000_000L, (int) (delay % 1_000_000L));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            reset();
            return;
        }
        lastSample = System.nanoTime();
        if (capped) {
            ecoFrames++;
            if (TRACE && !ecoLogged) {
                ecoLogged = true;
                IntelCompanion.LOGGER.info("ANV GPU eco active, target={} ns", period);
            }
            return;
        }
        previousPark = lastSample - now;
        if (assisted) mixedFrames++;
        delayedFrames++;
        delayedNanos += previousPark;
        if (previousPark > delay + 1_000_000L) reset();
        if (TRACE && !logged) {
            logged = true;
            IntelCompanion.LOGGER.info("ANV input pacing active, budget={} ns", delay);
        }
    }

    private static void resetHistory() {
        POLICY.reset();
        MIXED.reset();
    }

    private static void reset() {
        resetHistory();
        lastPollStart = previousPark = lastSample = 0;
        submits = 0;
    }
}
