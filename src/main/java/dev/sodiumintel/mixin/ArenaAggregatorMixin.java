package dev.sodiumintel.mixin;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import dev.sodiumintel.ArenaPoolPolicy;
import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.IntelHardware;
import dev.sodiumintel.UniformBindingDiagnostics;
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
    @Shadow @Final private GpuBuffer[] freeBuffers;
    @Shadow private int freeBufferCount;

    @Unique private long[] sodiumIntel$slotStamps;
    @Unique private long sodiumIntel$nextStamp;
    @Unique private long sodiumIntel$lastGetStartNs;
    @Unique private int sodiumIntel$lastGetPreFreeCount;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void sodiumIntel$initDeterministicPool(StagingBuffer stagingBuffer, CallbackInfo ci) {
        this.sodiumIntel$slotStamps = new long[this.freeBuffers.length];
    }

    @Inject(method = "getBufferOfSizeAtLeast", at = @At("HEAD"))
    private void sodiumIntel$diagGetHead(long size, CallbackInfoReturnable<GpuBuffer> cir) {
        if (UniformBindingDiagnostics.ENABLED) {
            this.sodiumIntel$lastGetStartNs = System.nanoTime();
            this.sodiumIntel$lastGetPreFreeCount = this.freeBufferCount;
        }
    }

    @Inject(method = "getBufferOfSizeAtLeast", at = @At("RETURN"))
    private void sodiumIntel$syncClaimedPoolSlot(long size, CallbackInfoReturnable<GpuBuffer> cir) {
        if (this.sodiumIntel$slotStamps != null) {
            for (int i = 0; i < this.freeBuffers.length; i++) {
                if (this.freeBuffers[i] == null && this.sodiumIntel$slotStamps[i] != 0L) {
                    this.sodiumIntel$slotStamps[i] = 0L;
                    break;
                }
            }
        }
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
        long[] sizes = new long[slots];
        for (int i = 0; i < slots; i++) {
            GpuBuffer existing = this.freeBuffers[i];
            if (existing != null && !existing.isClosed()) {
                sizes[i] = existing.size();
            } else if (existing != null) {
                this.freeBuffers[i] = null;
                this.sodiumIntel$slotStamps[i] = 0L;
                this.freeBufferCount = Math.max(0, this.freeBufferCount - 1);
            }
        }

        long maxPoolBytes = ArenaPoolPolicy.maxPoolBytes(IntelHardware.current());
        ArenaPoolPolicy.ReleasePlan plan = ArenaPoolPolicy.planRelease(
                sizes, this.sodiumIntel$slotStamps, buffer.size(), maxPoolBytes);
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
