package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuBuffer;
import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.TerrainBarrierBridge;
import dev.sodiumintel.VulkanCopyBatchControl;
import net.caffeinemc.mods.sodium.client.gpu.arena.BufferArena;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Collection;

/**
 * Batches multi-segment cross-buffer copies in {@code BufferArena.executeCopyCommands}
 * (region transfers and arena resizes) into multi-region {@code vkCmdCopyBuffer} calls with a
 * single usage-scoped barrier instead of emitting one full {@code ALL_COMMANDS} barrier per segment.
 *
 * <p>Strictly requires distinct non-null {@link VulkanGpuBuffer} handles ({@code src != dst} and
 * {@code src.vkBuffer() != dst.vkBuffer()}); in-place defragmentation copies never go through this
 * method and are also rejected by the handle guard.
 */
@Mixin(value = BufferArena.class, remap = false)
abstract class BufferArenaCopyBatchMixin {
    @WrapMethod(method = "executeCopyCommands")
    private void sodiumIntel$batchArenaCopies(
            Collection<?> commands,
            GpuBuffer src,
            GpuBuffer dst,
            Operation<Void> original) {
        if (dev.sodiumintel.GpuCapture.memory() && src!=null && dst!=null)
            dev.sodiumintel.GpuCapture.observe("copyBuffers",0,System.nanoTime(),src.size(),dst.size());
        if (commands == null || commands.size() <= 1
                || src == null || dst == null || src == dst
                || !(src instanceof VulkanGpuBuffer srcVk)
                || !(dst instanceof VulkanGpuBuffer dstVk)
                || srcVk.vkBuffer() == dstVk.vkBuffer()
                || !IntelCompanion.arenaCopyBatching()) {
            original.call(commands, src, dst);
            return;
        }
        VulkanCopyBatchControl batcher = TerrainBarrierBridge.activeVulkanBatcher();
        if (batcher == null || batcher.sodiumIntel$isCopyBatchActive()) {
            original.call(commands, src, dst);
            return;
        }
        batcher.sodiumIntel$beginCopyBatch();
        try {
            original.call(commands, src, dst);
        } finally {
            batcher.sodiumIntel$endCopyBatch();
        }
    }

    @WrapOperation(method = "executeCopyCommands", at = @At(value = "INVOKE", target =
            "Lcom/mojang/renderpearl/api/commands/CommandEncoder;copyToBuffer("
                    + "Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;"
                    + "Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;)V"))
    private void sodiumIntel$coalesceArenaCopy(
            CommandEncoder encoder, GpuBufferSlice src, GpuBufferSlice dst, Operation<Void> original) {
        if (dev.sodiumintel.GpuCapture.ENABLED) dev.sodiumintel.GpuCapture.migration(src.length());
        VulkanCopyBatchControl batcher = TerrainBarrierBridge.activeBatcherIfInBatch();
        if (batcher != null) {
            if (batcher.sodiumIntel$tryEnqueueSecondaryBatchedCopy(src, dst)) {
                return;
            }
            batcher.sodiumIntel$flushPendingBatchedCopies();
        }
        original.call(encoder, src, dst);
    }
}
