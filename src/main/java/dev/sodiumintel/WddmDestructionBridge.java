package dev.sodiumintel;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import dev.sodiumintel.mixin.FrontendGpuDeviceAccess;
import dev.sodiumintel.mixin.VulkanCommandEncoderAccess;

/**
 * Coordinates immediate destruction queue draining on world unload and client shutdown.
 */
public final class WddmDestructionBridge {
    private WddmDestructionBridge() {
    }

    public static DestructionPacingPolicy.AsyncBufferDestroyer.Snapshot snapshot() {
        if (!IntelHardware.allows(DriverPlan.Feature.WDDM_DESTRUCTION)) return null;
        GpuDevice device = RenderSystem.tryGetDevice();
        if (!(device instanceof FrontendGpuDeviceAccess frontend)) return null;
        if (!(frontend.sodiumIntel$backend() instanceof VulkanDevice vulkanDevice)) return null;
        VulkanCommandEncoder encoder = vulkanDevice.createCommandEncoder();
        if (encoder instanceof VulkanCommandEncoderAccess access
                && access.sodiumIntel$destroyQueue() instanceof DestructionQueueControl control)
            return control.sodiumIntel$snapshot();
        return null;
    }

    /**
     * Immediately drains all already-GPU-idle deferred buffers and disables offloading across the
     * next ring rotation so resources from an unloaded world never linger in memory.
     */
    public static void drainOnWorldUnload() {
        if (!IntelHardware.allows(DriverPlan.Feature.WDDM_DESTRUCTION)) return;
        GpuDevice device = RenderSystem.tryGetDevice();
        if (!(device instanceof FrontendGpuDeviceAccess frontend)) return;
        if (!(frontend.sodiumIntel$backend() instanceof VulkanDevice vulkanDevice)) return;
        VulkanCommandEncoder encoder = vulkanDevice.createCommandEncoder();
        if (encoder instanceof VulkanCommandEncoderAccess access
                && access.sodiumIntel$destroyQueue() instanceof DestructionQueueControl control) {
            control.sodiumIntel$drainOnUnload();
        }
    }

    /**
     * Proactively finishes already-GPU-idle off-thread buffer destructions before a large
     * native arena allocation ({@code >= 128 MiB}) so retired buffers do not coexist with the
     * incoming allocation in WDDM shared memory. Does not disable future async pacing.
     */
    public static boolean drainPendingAsyncBeforeLargeAlloc() {
        if (!IntelHardware.allows(DriverPlan.Feature.WDDM_DESTRUCTION)) return false;
        GpuDevice device = RenderSystem.tryGetDevice();
        if (!(device instanceof FrontendGpuDeviceAccess frontend)) return false;
        if (!(frontend.sodiumIntel$backend() instanceof VulkanDevice vulkanDevice)) return false;
        VulkanCommandEncoder encoder = vulkanDevice.createCommandEncoder();
        if (encoder instanceof VulkanCommandEncoderAccess access
                && access.sodiumIntel$destroyQueue() instanceof DestructionQueueControl control
                && control.sodiumIntel$pendingDeferredBytes() > 0L) {
            return control.sodiumIntel$drainPendingAsync();
        }
        return false;
    }
}
