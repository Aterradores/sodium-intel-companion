package dev.sodiumintel;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.GpuDevice;
import dev.sodiumintel.mixin.MappedStagingAccess;
import dev.sodiumintel.mixin.MojangStagingAccess;
import net.caffeinemc.mods.sodium.client.gpu.arena.staging.MojangStagingBuffer;
import net.caffeinemc.mods.sodium.client.gpu.arena.staging.StagingBuffer;

public final class RendererReloadStaging implements AutoCloseable {
    private static final int SODIUM_STAGING_BYTES = 32_000_000;
    private static final ThreadLocal<RendererReloadStaging> ACTIVE = new ThreadLocal<>();

    private final GpuDevice device;
    private final RendererReloadStaging previous;
    private StagingBuffer retained;

    private RendererReloadStaging(GpuDevice device, RendererReloadStaging previous) {
        this.device = device;
        this.previous = previous;
    }

    public static RendererReloadStaging begin() {
        if (!IntelCompanion.vulkanTransfers()) return null;
        var reload = new RendererReloadStaging(RenderSystem.getDevice(), ACTIVE.get());
        ACTIVE.set(reload);
        return reload;
    }

    public static boolean retain(StagingBuffer staging) {
        var reload = ACTIVE.get();
        if (!IntelCompanion.vulkanTransfers() || reload == null || reload.retained != null
                || reload.device != RenderSystem.tryGetDevice()
                || !(staging instanceof MojangStagingBuffer mojang)) {
            return false;
        }

        var mapped = ((MojangStagingAccess) mojang).sodiumIntel$mapped();
        if (mapped == null) return false;
        // The active device may already have changed before this renderer reload began.
        if (((StagingBufferOwner) mapped).sodiumIntel$ownerDevice() != reload.device) return false;

        var range = (MappedStagingAccess) mapped;
        if (range.sodiumIntel$capacity() != SODIUM_STAGING_BYTES) return false;
        if (!range.sodiumIntel$pendingCopies().isEmpty()) return false;
        // In Sodium 0.9.4 flip polls completed fences (timeout zero), it is not ByteBuffer.flip.
        // Reclaim first: rejecting a newly idle allocation would force 32 MB of extra churn.
        mapped.flip();
        if (range.sodiumIntel$remaining() != range.sodiumIntel$capacity()) return false;
        reload.retained = staging;
        return true;
    }

    public static StagingBuffer claim() {
        var reload = ACTIVE.get();
        if (reload == null || reload.device != RenderSystem.tryGetDevice()) return null;
        var staging = reload.retained;
        reload.retained = null;
        return staging;
    }

    @Override
    public void close() {
        if (previous == null) {
            ACTIVE.remove();
        } else {
            ACTIVE.set(previous);
        }
        if (retained != null) {
            var unclaimed = retained;
            retained = null;
            unclaimed.delete();
        }
    }
}
