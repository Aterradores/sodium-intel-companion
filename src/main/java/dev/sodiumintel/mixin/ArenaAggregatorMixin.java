package dev.sodiumintel.mixin;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import dev.sodiumintel.ArenaPoolPolicy;
import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.IntelHardware;
import dev.sodiumintel.UniformBindingDiagnostics;
import dev.sodiumintel.WddmDestructionBridge;
import net.caffeinemc.mods.sodium.client.gpu.arena.ArenaAggregator;
import net.caffeinemc.mods.sodium.client.gpu.arena.staging.StagingBuffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Arrays;
import java.util.Locale;

@Mixin(value = ArenaAggregator.class, remap = false)
abstract class ArenaAggregatorMixin {
    @Shadow public abstract long getGeometryDeviceUsedMemory();
    @Shadow public abstract long getGeometryDeviceAllocatedMemory();
    @Shadow @Final private GpuBuffer[] freeBuffers;
    @Shadow private int freeBufferCount;

    @Unique private static final long SODIUMINTEL$PROACTIVE_DRAIN_MIN_BYTES = 128L * 1024L * 1024L;
    @Unique private static final boolean SODIUMINTEL$PROACTIVE_DRAIN =
            !Boolean.getBoolean("sodiumintel.disableProactiveArenaDrain");
    @Unique private long[] sodiumIntel$slotStamps;
    @Unique private long[] sodiumIntel$slotSizes;
    @Unique private long sodiumIntel$nextStamp;
    @Unique private long sodiumIntel$lastGetStartNs;
    @Unique private int sodiumIntel$lastGetPreFreeCount;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void sodiumIntel$initDeterministicPool(StagingBuffer stagingBuffer, CallbackInfo ci) {
        this.sodiumIntel$slotStamps = new long[this.freeBuffers.length];
        this.sodiumIntel$slotSizes = new long[this.freeBuffers.length];
    }

    @Inject(method = "getBufferOfSizeAtLeast", at = @At("HEAD"))
    private void sodiumIntel$diagGetHead(long size, CallbackInfoReturnable<GpuBuffer> cir) {
        if (SODIUMINTEL$PROACTIVE_DRAIN && size >= SODIUMINTEL$PROACTIVE_DRAIN_MIN_BYTES
                && IntelCompanion.wddmBufferLifecycleOptimization()) {
            WddmDestructionBridge.drainPendingAsyncBeforeLargeAlloc();
        }
        if (UniformBindingDiagnostics.ENABLED || dev.sodiumintel.GpuCapture.memory()) {
            if (dev.sodiumintel.GpuCapture.memory()) {
                dev.sodiumintel.GpuCapture.observe("geometryBefore",0,System.nanoTime(),
                        getGeometryDeviceUsedMemory(), getGeometryDeviceAllocatedMemory());
                long pooled=0;
                for (GpuBuffer buffer : freeBuffers) if (buffer!=null) pooled+=buffer.size();
                dev.sodiumintel.GpuCapture.observe("pool",0,System.nanoTime(),freeBufferCount,pooled);
            }
            this.sodiumIntel$lastGetStartNs = System.nanoTime();
            this.sodiumIntel$lastGetPreFreeCount = this.freeBufferCount;
        }
    }

    @Inject(method = "getBufferOfSizeAtLeast", at = @At("RETURN"))
    private void sodiumIntel$syncClaimedPoolSlot(long size, CallbackInfoReturnable<GpuBuffer> cir) {
        if (dev.sodiumintel.GpuCapture.memory()) dev.sodiumintel.GpuCapture.observe(this.freeBufferCount < this.sodiumIntel$lastGetPreFreeCount ? "arenaReuse" : "arena",0,this.sodiumIntel$lastGetStartNs,size,cir.getReturnValue()==null?0:cir.getReturnValue().size());
        // Stamps on empty slots are ignored and replaced on release. No post-claim scan needed.
        if (UniformBindingDiagnostics.ENABLED) {
            long elapsedNs = System.nanoTime() - this.sodiumIntel$lastGetStartNs;
            GpuBuffer got = cir.getReturnValue();
            boolean reused = this.freeBufferCount < this.sodiumIntel$lastGetPreFreeCount;
            IntelCompanion.LOGGER.info(
                    "SODIUMINTEL_ARENA_DIAG event=get reqMiB={} gotMiB={} reused={} ms={} freeCount={}",
                    String.format(Locale.ROOT, "%.2f", size / 1048576.0),
                    String.format(Locale.ROOT, "%.2f", (got == null ? 0L : got.size()) / 1048576.0),
                    reused,
                    String.format(Locale.ROOT, "%.3f", elapsedNs / 1_000_000.0),
                    this.freeBufferCount);
        }
    }

    @Inject(method = "releaseBufferForReuse", at = @At("HEAD"), cancellable = true)
    private void sodiumIntel$deterministicRelease(GpuBuffer buffer, CallbackInfo ci) {
        if (!IntelCompanion.wddmBufferLifecycleOptimization()) return;
        this.sodiumIntel$insertIntoPool(buffer);
        ci.cancel();
    }

    @Inject(method = "delete", at = @At("TAIL"))
    private void sodiumIntel$resetStampsOnDelete(CallbackInfo ci) {
        if (this.sodiumIntel$slotStamps != null) {
            Arrays.fill(this.sodiumIntel$slotStamps, 0L);
        }
    }

    @Unique
    private void sodiumIntel$insertIntoPool(GpuBuffer buffer) {
        if (buffer == null || buffer.isClosed()) return;
        int slots = this.freeBuffers.length;
        // Render-thread confined, fully overwritten each time, never retained by a plan.
        long[] sizes = this.sodiumIntel$slotSizes;
        for (int i = 0; i < slots; i++) {
            GpuBuffer existing = this.freeBuffers[i];
            if (existing == buffer) return; // an alias must never occupy two slots
            sizes[i] = existing == null || existing.isClosed() ? 0L : existing.size();
            if (existing != null && sizes[i] <= 0L) {
                this.freeBuffers[i] = null;
                this.sodiumIntel$slotStamps[i] = 0L;
                this.freeBufferCount = Math.max(0, this.freeBufferCount - 1);
                if (!existing.isClosed()) existing.close();
            }
        }

        long maxPoolBytes = ArenaPoolPolicy.maxPoolBytes(IntelHardware.current());
        ArenaPoolPolicy.ReleasePlan plan = ArenaPoolPolicy.planRelease(
                sizes, this.sodiumIntel$slotStamps, buffer.size(), maxPoolBytes);
        if (UniformBindingDiagnostics.ENABLED) {
            IntelCompanion.LOGGER.info("SODIUMINTEL_ARENA_DIAG event=release bytes={} evictions={} rejected={}",
                    buffer.size(), plan.evictSlots().length, plan.closeIncoming());
        }
        if (plan.closeIncoming()) {
            buffer.close();
            return;
        }

        for (int evictIndex : plan.evictSlots()) {
            GpuBuffer victim = this.freeBuffers[evictIndex];
            if (victim != null) {
                this.freeBuffers[evictIndex] = null;
                this.sodiumIntel$slotStamps[evictIndex] = 0L;
                this.freeBufferCount = Math.max(0, this.freeBufferCount - 1);
                if (!victim.isClosed()) {
                    victim.close();
                }
            }
        }

        int target = plan.targetSlot();
        this.freeBuffers[target] = buffer;
        this.sodiumIntel$slotStamps[target] = ++this.sodiumIntel$nextStamp;
        this.freeBufferCount++;
    }
}
