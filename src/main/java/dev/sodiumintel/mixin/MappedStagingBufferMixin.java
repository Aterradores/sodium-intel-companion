package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.GpuDevice;
import dev.sodiumintel.FrameCapture;
import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.StagingBufferOwner;
import dev.sodiumintel.TerrainBarrierBridge;
import dev.sodiumintel.VulkanCopyBatchControl;
import it.unimi.dsi.fastutil.PriorityQueue;
import net.caffeinemc.mods.sodium.client.gpu.arena.staging.MappedStagingBuffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.ByteBuffer;
import java.util.List;

@Mixin(value = MappedStagingBuffer.class, remap = false)
abstract class MappedStagingBufferMixin implements StagingBufferOwner {
    @Shadow @Final private int capacity;
    @Shadow private int remaining;
    @Shadow @Final private PriorityQueue<?> fencedRegions;
    @Shadow public abstract void flip();
    @Unique private boolean sodiumIntel$retriedReclaim;
    @Unique private GpuDevice sodiumIntel$ownerDevice;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void sodiumIntel$rememberOwner(CallbackInfo callback) {
        sodiumIntel$ownerDevice = RenderSystem.getDevice();
    }

    @Override
    public GpuDevice sodiumIntel$ownerDevice() {
        return sodiumIntel$ownerDevice;
    }

    @Inject(method = "consolidateCopies", at = @At("HEAD"), cancellable = true)
    private static void sodiumIntel$singleCopy(PriorityQueue<?> copies, CallbackInfoReturnable<List<?>> callback) {
        if (copies.size() == 1 && IntelCompanion.vulkanTransfers()) {
            // This queue exclusively owns its commands. No merge or defensive copy is needed
            // for a single command, which flush consumes immediately without changing it.
            callback.setReturnValue(List.of(copies.dequeue()));
        }
    }

    @Inject(method = "flip", at = @At("HEAD"))
    private void sodiumIntel$startReclamationCycle(CallbackInfo callback) {
        sodiumIntel$retriedReclaim = false;
    }

    @Inject(method = "enqueueCopy", at = @At("HEAD"))
    private void sodiumIntel$retryCompletedFences(ByteBuffer data, GpuBuffer dest, long offset, CallbackInfo callback) {
        int bytes = data.remaining();
        if (!sodiumIntel$retriedReclaim && bytes > remaining && bytes <= capacity
                && !fencedRegions.isEmpty() && IntelCompanion.vulkanTransfers()) {
            // Sodium's flip polls without waiting. A submit may have completed after the regular update.
            int previous = remaining;
            flip();
            sodiumIntel$retriedReclaim = true;
            FrameCapture.noteReclaimedStaging(remaining - previous);
        }
    }

    @Inject(method = "enqueueCopy", at = @At(value = "INVOKE", target =
            "Lcom/mojang/renderpearl/api/commands/CommandEncoder;writeToBuffer(Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;Ljava/nio/ByteBuffer;)V"))
    private void sodiumIntel$recordSpill(ByteBuffer data, GpuBuffer dest, long offset, CallbackInfo callback) {
        FrameCapture.noteStagingSpill(data.remaining());
    }

    @WrapMethod(method = "flush")
    private void sodiumIntel$batchFlushCopyBarriers(Operation<Void> original) {
        VulkanCopyBatchControl batcher = IntelCompanion.copyBarrierBatching()
                ? TerrainBarrierBridge.activeVulkanBatcher()
                : null;
        if (batcher == null) {
            original.call();
            return;
        }
        batcher.sodiumIntel$beginCopyBatch();
        try {
            original.call();
        } finally {
            batcher.sodiumIntel$endCopyBatch();
        }
    }

    @WrapOperation(method = "flush", at = @At(value = "INVOKE", target =
            "Lcom/mojang/renderpearl/api/commands/CommandEncoder;copyToBuffer("
                    + "Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;"
                    + "Lcom/mojang/renderpearl/api/buffers/GpuBufferSlice;)V"))
    private void sodiumIntel$coalesceBatchedCopy(
            CommandEncoder encoder, GpuBufferSlice src, GpuBufferSlice dst, Operation<Void> original) {
        VulkanCopyBatchControl batcher = TerrainBarrierBridge.activeBatcherIfInBatch();
        if (batcher != null) {
            if (batcher.sodiumIntel$tryEnqueueSecondaryBatchedCopy(src, dst)) {
                return;
            }
            // Preserve strict copy order before falling back to a direct copyToBuffer call.
            batcher.sodiumIntel$flushPendingBatchedCopies();
        }
        original.call(encoder, src, dst);
    }
}
