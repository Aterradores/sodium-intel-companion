package dev.sodiumintel;

import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

import java.io.IOException;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

public final class FrameCapture {
    static final long SPIKE_33_NS = 33_333_333L;
    static final long SPIKE_50_NS = 50_000_000L;
    static final long SPIKE_100_NS = 100_000_000L;
    static final String CSV_HEADER =
            "frame,elapsed_ns,frame_ns,upload_cpu_ns,mapped_staging_spill_bytes,reclaimed_staging_bytes,"
                    + "backend,gpu,driver,pacing,worker_headroom,intel_architecture,intel_driver_branch,wddm_driver,gc_count,gc_pause_ms\n";

    private static final int MAX_FRAMES = 60_000;
    private static final boolean PROFILE_IRIS = resolveIrisProfilerEnabled();
    private static int autoSeconds = PROFILE_IRIS ? Integer.getInteger("sodiumintel.irisProfiler.autoSeconds", 0) : 0;
    private static volatile IrisFrameProfiler profiler;
    private static Session active;

    private FrameCapture() {
    }

    static boolean isIrisProfilerEnabled(boolean requested, String irisVersion) {
        return requested && MakeUpShaderPolicy.isSupportedIrisVersion(irisVersion);
    }

    private static boolean resolveIrisProfilerEnabled() {
        boolean requested = Boolean.getBoolean("sodiumintel.irisProfiler");
        if (!requested) return false;
        try {
            String irisVersion = FabricLoader.getInstance().getModContainer("iris")
                    .map(mod -> mod.getMetadata().getVersion().getFriendlyString())
                    .orElse(null);
            return isIrisProfilerEnabled(true, irisVersion);
        } catch (RuntimeException loaderUnavailable) {
            return false;
        }
    }

    static int start(FabricClientCommandSource source, int seconds) {
        if (!IntelSettings.startup().has(DriverPlan.Feature.FRAME_CAPTURE)) {
            source.sendError(Component.translatable("sodium_intel.capture.disabled"));
            return 0;
        }
        var client = source.getClient();
        if (active != null || client.level == null) {
            source.sendError(Component.translatable(active != null ? "sodium_intel.capture.active" : "sodium_intel.capture.no_world"));
            return 0;
        }
        begin(client, seconds);
        source.sendFeedback(Component.translatable("sodium_intel.capture.started", seconds));
        return 1;
    }

    private static void begin(Minecraft client, int seconds) {
        autoSeconds = 0;
        active = new Session(client, client.level, IntelHardware.current(), IntelSettings.values(), seconds);
        if (PROFILE_IRIS) profiler = new IrisFrameProfiler();
    }

    public static IrisFrameProfiler.Window irisFrame() {
        var capture = profiler;
        return capture == null ? null : capture.current();
    }

    static int stop(FabricClientCommandSource source) {
        if (active == null) {
            source.sendError(Component.translatable("sodium_intel.capture.inactive"));
            return 0;
        }
        finish(false);
        return 1;
    }

    static void onShutdown() {
        if (active != null) finish(true);
    }

    public static boolean isActive() {
        return active != null;
    }

    public static void noteUploadTime(long elapsedNanos) {
        if (active != null) active.uploadTime += elapsedNanos;
    }

    public static void noteStagingSpill(int bytes) {
        if (active != null) active.spillBytes += bytes;
    }

    public static void noteReclaimedStaging(int bytes) {
        if (active != null) active.reclaimedBytes += bytes;
    }

    public static void endFrame(long duration) {
        var session = active;
        if (session == null) {
            if (PROFILE_IRIS && autoSeconds >= 5 && autoSeconds <= 120) {
                var client = Minecraft.getInstance();
                if (client.level != null && client.gui.screen() == null && client.isWindowActive()
                        && !client.isPaused() && client.gui.overlay() == null) {
                    begin(client, autoSeconds);
                }
            }
            return;
        }

        var client = session.client;
        if (client.level != session.level || !session.settings.equals(IntelSettings.values())
                || session.profile != IntelHardware.current()) {
            finish(false);
            return;
        }

        long elapsed = System.nanoTime() - session.started;
        boolean eligible = client.gui.screen() == null && client.gui.overlay() == null
                && client.isWindowActive() && !client.isPaused();
        boolean record = duration > 0 && eligible && session.previousFrameEligible;
        var irisSample = PROFILE_IRIS ? profiler.rotate(record) : null;
        long gcCountNow = totalGcCount(session.gcBeans);
        long gcTimeMsNow = totalGcTimeMs(session.gcBeans);
        long deltaGcCount = Math.max(0L, gcCountNow - session.lastGcCount);
        long deltaGcTimeMs = Math.max(0L, gcTimeMsNow - session.lastGcTimeMs);
        session.lastGcCount = gcCountNow;
        session.lastGcTimeMs = gcTimeMsNow;

        if (record) {
            int index = session.frames++;
            if (PROFILE_IRIS) session.iris[index] = irisSample;
            session.elapsedNanos[index] = elapsed;
            session.frameNanos[index] = duration;
            session.uploadNanos[index] = session.uploadTime;
            session.mappedSpillBytes[index] = session.spillBytes;
            session.reclaimedStagingBytes[index] = session.reclaimedBytes;
            session.frameGcCount[index] = (int) Math.min(Integer.MAX_VALUE, deltaGcCount);
            session.frameGcPauseMs[index] = (int) Math.min(Integer.MAX_VALUE, deltaGcTimeMs);
        }
        session.previousFrameEligible = eligible;
        session.uploadTime = 0;
        session.spillBytes = 0;
        session.reclaimedBytes = 0;

        if (elapsed >= session.duration || session.frames == session.frameNanos.length) finish(false);
    }

    public static Summary summarize(long[] frameNanos, int[] frameGcCount, int[] frameGcPauseMs,
                                    int count, IntelHardware.Profile profile) {
        String arch = profile == null ? IntelHardware.Architecture.UNKNOWN.name() : profile.architecture().name();
        String branch = profile == null ? IntelHardware.DriverBranch.OTHER.name() : profile.driverBranch().name();
        String wddm = profile == null ? "" : profile.wddmDriverVersion();
        if (count <= 0) {
            return new Summary(0, 0.0, 0.0, 0.0, 0.0, 0, 0, 0, 0L, 0L, 0, 0, arch, branch, wddm);
        }

        long[] sorted = Arrays.copyOf(frameNanos, count);
        Arrays.sort(sorted);

        long totalNanos = 0L;
        int over33 = 0;
        int over50 = 0;
        int over100 = 0;
        long gcCollections = 0L;
        long gcPauseMs = 0L;
        int maxFrameGcPauseMs = 0;
        int framesWithGc = 0;

        for (int i = 0; i < count; i++) {
            long ns = frameNanos[i];
            totalNanos += ns;
            if (ns > SPIKE_33_NS) over33++;
            if (ns > SPIKE_50_NS) over50++;
            if (ns > SPIKE_100_NS) over100++;

            int gcCount = frameGcCount != null && i < frameGcCount.length ? Math.max(0, frameGcCount[i]) : 0;
            int gcMs = frameGcPauseMs != null && i < frameGcPauseMs.length ? Math.max(0, frameGcPauseMs[i]) : 0;
            gcCollections += gcCount;
            gcPauseMs += gcMs;
            if (gcMs > maxFrameGcPauseMs) maxFrameGcPauseMs = gcMs;
            if (gcCount > 0 || gcMs > 0) framesWithGc++;
        }

        double avgMs = (totalNanos / (double) count) / 1_000_000.0;
        double p95Ms = percentileMs(sorted, 0.95);
        double p99Ms = percentileMs(sorted, 0.99);
        double maxMs = sorted[count - 1] / 1_000_000.0;

        return new Summary(count, avgMs, p95Ms, p99Ms, maxMs,
                over33, over50, over100, gcCollections, gcPauseMs, maxFrameGcPauseMs, framesWithGc,
                arch, branch, wddm);
    }

    private static double percentileMs(long[] sorted, double percentile) {
        if (sorted.length == 0) return 0.0;
        double position = (sorted.length - 1) * percentile;
        int lo = (int) Math.floor(position);
        int hi = Math.min(sorted.length - 1, lo + 1);
        double fraction = position - lo;
        double nanos = sorted[lo] * (1.0 - fraction) + sorted[hi] * fraction;
        return nanos / 1_000_000.0;
    }

    private static long totalGcCount(GarbageCollectorMXBean[] beans) {
        long total = 0L;
        for (int i = 0; i < beans.length; i++) {
            long count = beans[i].getCollectionCount();
            if (count > 0L) total += count;
        }
        return total;
    }

    private static long totalGcTimeMs(GarbageCollectorMXBean[] beans) {
        long total = 0L;
        for (int i = 0; i < beans.length; i++) {
            long time = beans[i].getCollectionTime();
            if (time > 0L) total += time;
        }
        return total;
    }

    private static void finish(boolean shuttingDown) {
        Session completed = active;
        active = null;
        if (PROFILE_IRIS) {
            var capture = profiler;
            profiler = null;
            capture.close();
            IntelCompanion.LOGGER.info("SODIUMINTEL_IRIS_CAPTURE {}", capture.report());
        }
        try {
            var destruction = WddmDestructionBridge.snapshot();
            IntelCompanion.LOGGER.info("SODIUMINTEL_DQ_CAPTURE lifetime_snapshot_logical_bytes={}",
                    destruction == null ? "unavailable" : destruction);
        } catch (RuntimeException error) {
            IntelCompanion.LOGGER.warn("SODIUMINTEL_DQ_CAPTURE snapshot unavailable", error);
        }
        if (shuttingDown) {
            save(completed, false);
        } else {
            Util.ioPool().execute(() -> save(completed, true));
        }
    }

    private static void save(Session session, boolean notify) {
        var client = session.client;
        if (session.frames == 0) {
            IntelCompanion.LOGGER.info("Frame capture ended without active world frames");
            if (notify) client.execute(() -> client.showDebugChat(Component.translatable("sodium_intel.capture.empty")));
            return;
        }
        Summary summary = summarize(session.frameNanos, session.frameGcCount, session.frameGcPauseMs,
                session.frames, session.profile);
        try {
            Path directory = client.gameDirectory.toPath().resolve("sodium-intel-captures");
            Files.createDirectories(directory);
            Path temporary = Files.createTempFile(directory, "frames-", ".partial");
            String name = temporary.getFileName().toString().replace(".partial", ".csv");
            Path file = directory.resolve(name);
            try {
                try (var output = Files.newBufferedWriter(temporary)) {
                    output.write(PROFILE_IRIS ? CSV_HEADER.stripTrailing() + IrisFrameProfiler.CSV_SUFFIX + "\n" : CSV_HEADER);
                    String metadata = "," + quote(session.profile.backend()) + "," + quote(session.profile.name())
                            + "," + quote(session.profile.driver()) + "," + session.settings.pacing()
                            + "," + session.settings.workerHeadroom()
                            + "," + quote(summary.intelArchitecture())
                            + "," + quote(summary.driverBranch())
                            + "," + quote(summary.wddmDriver());
                    for (int i = 0; i < session.frames; i++) {
                        output.write((i + 1) + "," + session.elapsedNanos[i] + "," + session.frameNanos[i] + ","
                                + session.uploadNanos[i] + "," + session.mappedSpillBytes[i] + "," + session.reclaimedStagingBytes[i]
                                + metadata + "," + session.frameGcCount[i] + "," + session.frameGcPauseMs[i]
                                + (PROFILE_IRIS ? session.iris[i].csvSuffix() : "") + "\n");
                    }
                }
                Files.move(temporary, file);
            } finally {
                Files.deleteIfExists(temporary);
            }
            String branchLabel = summary.wddmDriver().isEmpty()
                    ? summary.driverBranch()
                    : summary.driverBranch() + "(" + summary.wddmDriver() + ")";
            IntelCompanion.LOGGER.info(
                    "Saved {} frame samples to {} | profile={} branch={} | avg={}ms p95={}ms p99={}ms max={}ms | spikes >33ms={} >50ms={} >100ms={} | gc_pauses={} gc_ms={} max_gc_ms={} gc_frames={}",
                    summary.frames(), file, summary.intelArchitecture(), branchLabel,
                    formatMs(summary.avgMs()), formatMs(summary.p95Ms()), formatMs(summary.p99Ms()), formatMs(summary.maxMs()),
                    summary.spikesOver33ms(), summary.spikesOver50ms(), summary.spikesOver100ms(),
                    summary.gcCollections(), summary.gcPauseMs(), summary.maxFrameGcPauseMs(), summary.framesWithGc());
            if (notify) {
                client.execute(() -> {
                    client.showDebugChat(Component.translatable("sodium_intel.capture.saved", summary.frames(), file.toString()));
                    client.showDebugChat(Component.translatable("sodium_intel.capture.summary",
                            summary.intelArchitecture(), branchLabel,
                            summary.spikesOver33ms(), summary.spikesOver50ms(), summary.spikesOver100ms(),
                            summary.gcCollections(), summary.gcPauseMs()));
                });
            }
        } catch (IOException error) {
            IntelCompanion.LOGGER.error("Could not save frame capture", error);
            if (notify) client.execute(() -> client.showDebugChat(
                    Component.translatable("sodium_intel.capture.error")));
        }
    }

    private static String formatMs(double ms) {
        return String.format(Locale.ROOT, "%.2f", ms);
    }

    private static String quote(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    public record Summary(
            int frames,
            double avgMs,
            double p95Ms,
            double p99Ms,
            double maxMs,
            int spikesOver33ms,
            int spikesOver50ms,
            int spikesOver100ms,
            long gcCollections,
            long gcPauseMs,
            int maxFrameGcPauseMs,
            int framesWithGc,
            String intelArchitecture,
            String driverBranch,
            String wddmDriver) {
    }

    private static final class Session {
        private final Minecraft client;
        private final ClientLevel level;
        private final IntelHardware.Profile profile;
        private final IntelSettings.Values settings;
        private final GarbageCollectorMXBean[] gcBeans;
        private final long started = System.nanoTime();
        private final long duration;
        private final long[] elapsedNanos = new long[MAX_FRAMES];
        private final long[] frameNanos = new long[MAX_FRAMES];
        private final long[] uploadNanos = new long[MAX_FRAMES];
        private final long[] mappedSpillBytes = new long[MAX_FRAMES];
        private final int[] reclaimedStagingBytes = new int[MAX_FRAMES];
        private final int[] frameGcCount = new int[MAX_FRAMES];
        private final int[] frameGcPauseMs = new int[MAX_FRAMES];
        private final IrisFrameProfiler.Window[] iris = PROFILE_IRIS ? new IrisFrameProfiler.Window[MAX_FRAMES] : null;
        private int frames;
        private long uploadTime;
        private long spillBytes;
        private int reclaimedBytes;
        private long lastGcCount;
        private long lastGcTimeMs;
        private boolean previousFrameEligible;

        Session(Minecraft client, ClientLevel level, IntelHardware.Profile profile, IntelSettings.Values settings, int seconds) {
            this.client = client;
            this.level = level;
            this.profile = profile;
            this.settings = settings;
            this.duration = TimeUnit.SECONDS.toNanos(seconds);
            this.gcBeans = ManagementFactory.getGarbageCollectorMXBeans().toArray(GarbageCollectorMXBean[]::new);
            this.lastGcCount = totalGcCount(this.gcBeans);
            this.lastGcTimeMs = totalGcTimeMs(this.gcBeans);
        }
    }
}
