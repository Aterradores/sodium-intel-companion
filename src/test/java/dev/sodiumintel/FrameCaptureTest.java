package dev.sodiumintel;

import com.mojang.renderpearl.api.device.DeviceType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FrameCaptureTest {
    @Test
    void summarizesSpikesPercentilesGcPausesAndIntelProfile() {
        IntelHardware.Profile profile = IntelHardware.identify(
                "0x8086",
                "Intel(R) UHD Graphics 620",
                "Vulkan",
                "1.3.215 Intel Corporation Intel driver",
                "31.0.101.2141",
                DeviceType.INTEGRATED,
                true,
                0x5917,
                (1 << 22) | (3 << 12) | 215,
                new IntelHardware.MemoryTopology(true, false));

        long[] frameNanos = {
                10_000_000L,  // 10.0 ms
                33_333_333L,  // exact 33.333333 ms boundary -> NOT >33ms
                33_333_334L,  // >33ms only
                50_000_000L,  // >33ms, exact 50 ms boundary -> NOT >50ms
                50_000_001L,  // >33ms and >50ms
                100_000_000L, // >33ms and >50ms, exact 100 ms boundary -> NOT >100ms
                100_000_001L, // >33ms, >50ms, >100ms
                150_000_000L  // >33ms, >50ms, >100ms
        };
        int[] gcCounts = {0, 0, 1, 0, 0, 1, 0, 2};
        int[] gcPauseMs = {0, 0, 4, 0, 0, 12, 0, 27};

        FrameCapture.Summary summary = FrameCapture.summarize(frameNanos, gcCounts, gcPauseMs, frameNanos.length, profile);

        assertEquals(8, summary.frames());
        assertEquals(6, summary.spikesOver33ms());
        assertEquals(4, summary.spikesOver50ms());
        assertEquals(2, summary.spikesOver100ms());
        assertEquals(150.0, summary.maxMs(), 0.001);
        assertEquals(65.833, summary.avgMs(), 0.01);
        assertTrue(summary.p95Ms() > 100.0 && summary.p95Ms() <= 150.0);
        assertTrue(summary.p99Ms() >= summary.p95Ms() && summary.p99Ms() <= 150.0);
        assertEquals(4L, summary.gcCollections());
        assertEquals(43L, summary.gcPauseMs());
        assertEquals(27, summary.maxFrameGcPauseMs());
        assertEquals(3, summary.framesWithGc());
        assertEquals("GEN9_5_LEGACY", summary.intelArchitecture());
        assertEquals("WINDOWS_LEGACY_21XX", summary.driverBranch());
        assertEquals("31.0.101.2141", summary.wddmDriver());
    }

    @Test
    void handlesEmptyCaptureAndNullProfileSafely() {
        FrameCapture.Summary summary = FrameCapture.summarize(new long[0], new int[0], new int[0], 0, null);
        assertEquals(0, summary.frames());
        assertEquals(0, summary.spikesOver33ms());
        assertEquals(0, summary.spikesOver50ms());
        assertEquals(0, summary.spikesOver100ms());
        assertEquals(0L, summary.gcCollections());
        assertEquals(0L, summary.gcPauseMs());
        assertEquals("UNKNOWN", summary.intelArchitecture());
        assertEquals("OTHER", summary.driverBranch());
        assertEquals("", summary.wddmDriver());
    }

    @Test
    void preservesExistingCsvColumnsAndAppendsTelemetryColumns() {
        assertTrue(FrameCapture.CSV_HEADER.startsWith(
                "frame,elapsed_ns,frame_ns,upload_cpu_ns,mapped_staging_spill_bytes,reclaimed_staging_bytes,"
                        + "backend,gpu,driver,pacing,worker_headroom,"));
        assertTrue(FrameCapture.CSV_HEADER.endsWith(
                "intel_architecture,intel_driver_branch,wddm_driver,gc_count,gc_pause_ms\n"));
    }

    @Test
    void irisProfilerRequiresBothOptInAndSupportedIrisVersion() {
        assertTrue(FrameCapture.isIrisProfilerEnabled(true, MakeUpShaderPolicy.SUPPORTED_IRIS_VERSION));
        assertTrue(!FrameCapture.isIrisProfilerEnabled(false, MakeUpShaderPolicy.SUPPORTED_IRIS_VERSION));
        assertTrue(!FrameCapture.isIrisProfilerEnabled(true, "1.11.7+mc26.3"));
        assertTrue(!FrameCapture.isIrisProfilerEnabled(true, null));
        assertTrue(!FrameCapture.isIrisProfilerEnabled(true, ""));
    }
}
