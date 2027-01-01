package dev.sodiumintel;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import dev.sodiumintel.mixin.FrontendGpuDeviceAccess;

/**
 * Resolves the active Vulkan copy-batching controller and tracks optional diagnostics counters
 * (zero overhead when {@code -Dsodiumintel.diagnostics=true} is not set).
 */
public final class TerrainBarrierBridge {
    private static long flushesBatched;
    private static long primaryCopies;
    private static long secondaryCopiesCoalesced;
    private static long multiRegionCopyCalls, inputRegions, emittedRegions;
    private static long intermediateBarriersSuppressed;
    private static long scopedBarriersEmitted;
    private static long fallbackBarriersEmitted;
    private static long overlapBarriersEmitted;

    private TerrainBarrierBridge() {
    }

    public static VulkanCopyBatchControl activeVulkanBatcher() {
        GpuDevice device = RenderSystem.tryGetDevice();
        if (!(device instanceof FrontendGpuDeviceAccess frontend)) return null;
        if (!(frontend.sodiumIntel$backend() instanceof VulkanDevice vulkanDevice)) return null;
        VulkanCommandEncoder encoder = vulkanDevice.createCommandEncoder();
        return encoder instanceof VulkanCopyBatchControl control ? control : null;
    }

    public static VulkanCopyBatchControl activeBatcherIfInBatch() {
        VulkanCopyBatchControl batcher = activeVulkanBatcher();
        return batcher != null && batcher.sodiumIntel$isCopyBatchActive() ? batcher : null;
    }

    public static void notePrimaryCopySuppressed() {
        if (!UniformBindingDiagnostics.ENABLED) return;
        primaryCopies++;
        intermediateBarriersSuppressed++;
    }

    public static void noteSecondaryCopyCoalesced() {
        if (!UniformBindingDiagnostics.ENABLED) return;
        secondaryCopiesCoalesced++;
        intermediateBarriersSuppressed++;
    }

    public static void noteMultiRegionCopyCall(int input, int output) {
        if (!UniformBindingDiagnostics.ENABLED) return;
        multiRegionCopyCalls++;
        inputRegions += input;
        emittedRegions += output;
    }

    public static void noteOverlapBarrier() {
        if (!UniformBindingDiagnostics.ENABLED) return;
        overlapBarriersEmitted++;
    }

    public static void noteBatchCompleted(TerrainBarrierPolicy.BarrierMasks emitted) {
        if (!UniformBindingDiagnostics.ENABLED || emitted == null) return;
        flushesBatched++;
        if (emitted.scoped()) {
            scopedBarriersEmitted++;
        } else {
            fallbackBarriersEmitted++;
        }
    }

    public static void logDiagnostics() {
        if (!UniformBindingDiagnostics.ENABLED) return;
        IntelCompanion.LOGGER.info(
                "SODIUMINTEL_BARRIER_DIAG flushes={} primary_copies={} secondary_coalesced={} multi_region_calls={} intermediate_suppressed={} scoped_barriers={} fallback_barriers={} overlap_barriers={} input_regions={} emitted_regions={}",
                flushesBatched, primaryCopies, secondaryCopiesCoalesced, multiRegionCopyCalls,
                intermediateBarriersSuppressed, scopedBarriersEmitted, fallbackBarriersEmitted, overlapBarriersEmitted, inputRegions, emittedRegions);
    }
}
