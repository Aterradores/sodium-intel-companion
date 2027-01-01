package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.renderpearl.backend.vulkan.DestructionQueue;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuBuffer;
import dev.sodiumintel.DestructionPacingPolicy;
import dev.sodiumintel.DestructionQueueControl;
import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.IntelHardware;
import dev.sodiumintel.UniformBindingDiagnostics;
import it.unimi.dsi.fastutil.objects.ReferenceArrayList;
import it.unimi.dsi.fastutil.objects.ReferenceList;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Mixin(value = DestructionQueue.class, remap = false)
abstract class DestructionQueueMixin implements DestructionQueueControl {
    @Shadow @Final private DestructionQueue.Destroyer<Object> destroyCallback;
    @Shadow @Final private ReferenceList<ReferenceArrayList<Object>> destructionQueues;
    @Shadow private int currentDestructionQueueIndex;

    @Unique private DestructionPacingPolicy.AsyncBufferDestroyer<VulkanGpuBuffer.Direct> sodiumIntel$asyncDestroyer;
    @Unique private boolean sodiumIntel$forceFullDrain;
    @Unique private int sodiumIntel$bypassPacingRotates;

    @WrapMethod(method = "close")
    private void sodiumIntel$drainEverythingOnClose(Operation<Void> original) {
        this.sodiumIntel$forceFullDrain = true;
        try {
            if (this.sodiumIntel$asyncDestroyer != null) {
                this.sodiumIntel$asyncDestroyer.drainAndWait();
            }
            original.call();
        } finally {
            try {
                if (this.sodiumIntel$asyncDestroyer != null) {
                    this.sodiumIntel$asyncDestroyer.close();
                }
            } finally {
                this.sodiumIntel$forceFullDrain = false;
                this.sodiumIntel$bypassPacingRotates = 0;
            }
        }
    }

    @WrapMethod(method = "rotate")
    private boolean sodiumIntel$offloadLargeBufferDestructions(Operation<Boolean> original) {
        boolean bypass = this.sodiumIntel$forceFullDrain
                || this.sodiumIntel$bypassPacingRotates > 0
                || !IntelCompanion.wddmBufferLifecycleOptimization();
        if (bypass) {
            if (this.sodiumIntel$bypassPacingRotates > 0) {
                this.sodiumIntel$bypassPacingRotates--;
            }
            boolean hadPending = this.sodiumIntel$drainAsyncPending();
            boolean rotated = original.call();
            return rotated || hadPending;
        }

        // Build and validate the candidate batch while the ring still owns the slot.
        // An exception in admission leaves the original index and slot intact.
        int nextIndex = (this.currentDestructionQueueIndex + 1) % this.destructionQueues.size();
        ReferenceArrayList<Object> toDestroy = this.destructionQueues.get(nextIndex);
        if (toDestroy.isEmpty()) {
            // No callbacks can add entries during an empty rotation. Keep this empty list in place.
            this.currentDestructionQueueIndex = nextIndex;
            return false;
        }
        ReferenceArrayList<Object> replacement = new ReferenceArrayList<>();
        List<VulkanGpuBuffer.Direct> asyncBuffers = null;
        List<Integer> asyncIndices = null;
        for (int i = 0; i < toDestroy.size(); i++) {
            Object item = toDestroy.get(i);
            if (item instanceof VulkanGpuBuffer.Direct buffer && DestructionPacingPolicy.shouldPaceBuffer(buffer.size())) {
                if (asyncBuffers == null) {
                    asyncBuffers = new ArrayList<>();
                    asyncIndices = new ArrayList<>();
                }
                boolean duplicate = false;
                for (VulkanGpuBuffer.Direct existing : asyncBuffers) {
                    if (existing == buffer) { duplicate = true; break; }
                }
                if (duplicate) {
                    // One resource must never be submitted twice, even if the native slot contains aliases.
                    // A failed admission can still leave this slot to the original close path,
                    // which does not skip null entries. No previously recorded index shifts.
                    toDestroy.remove(i--);
                } else {
                    asyncBuffers.add(buffer);
                    asyncIndices.add(i);
                }
            }
        }
        boolean submitted = false;
        long admissionStart = UniformBindingDiagnostics.ENABLED && asyncBuffers != null ? System.nanoTime() : 0L;
        if (asyncBuffers != null) {
            long[] sizes = new long[asyncBuffers.size()];
            for (int i = 0; i < sizes.length; i++) sizes[i] = asyncBuffers.get(i).size();
            try {
                submitted = this.sodiumIntel$ensureAsyncDestroyer().submitBatch(
                        asyncBuffers, sizes, DestructionPacingPolicy.softPendingBytesThreshold(IntelHardware.current()));
            } catch (DestructionPacingPolicy.AsyncBufferDestroyer.AlreadyOwnedException conflict) {
                // The original submitter or the worker remains the sole owner.
                // Remove only those aliases; leave all unaccepted resources in the original slot.
                for (int i = 0; i < toDestroy.size(); i++) {
                    Object item = toDestroy.get(i);
                    for (Object owned : conflict.identities()) {
                        if (item == owned) { toDestroy.remove(i--); break; }
                    }
                }
                throw conflict;
            }
        }
        long admissionNs = UniformBindingDiagnostics.ENABLED && asyncBuffers != null
                ? System.nanoTime() - admissionStart : 0L;
        // Once accepted, only the worker owns these items; never fall back on them.
        if (submitted) for (int index : asyncIndices) toDestroy.set(index, null);
        this.destructionQueues.set(nextIndex, replacement);
        this.currentDestructionQueueIndex = nextIndex;

        int immediateCount = 0;
        for (int i = 0; i < toDestroy.size(); i++) if (toDestroy.get(i) != null) immediateCount++;
        int destroyedCount = submitted ? asyncBuffers.size() : 0;
        long syncStart = UniformBindingDiagnostics.ENABLED && immediateCount > 0 ? System.nanoTime() : 0L;
        if (immediateCount > 0) {
            boolean began = false;
            try {
                this.destroyCallback.begin(immediateCount);
                began = true;
                for (int i = 0; i < toDestroy.size(); i++) {
                    Object item = toDestroy.get(i);
                    if (item == null) continue;
                    // Never retry an item after entering a native callback: outcome may be uncertain.
                    toDestroy.set(i, null);
                    this.destroyCallback.destroy(item);
                    destroyedCount++;
                }
            } finally {
                try {
                    if (began) this.destroyCallback.end();
                } finally {
                    // Preserve unattempted resources if begin/destroy/end throws.
                    // Keep entries added to the replacement slot during callbacks as well.
                    for (int i = 0; i < toDestroy.size(); i++) {
                        Object item = toDestroy.get(i);
                        if (item != null) replacement.add(item);
                    }
                }
            }
        }
        if (UniformBindingDiagnostics.ENABLED) {
            long syncNs = immediateCount == 0 ? 0L : System.nanoTime() - syncStart;
            IntelCompanion.LOGGER.info(
                    "SODIUMINTEL_DQ_DIAG event=rotate offered={} accepted={} rejected={} admissionNs={} syncCount={} syncNs={} worker={}",
                    asyncBuffers == null ? 0 : asyncBuffers.size(), submitted, asyncBuffers != null && !submitted,
                    admissionNs, immediateCount, syncNs, this.sodiumIntel$snapshot());
        }
        return destroyedCount > 0;
    }

    @Override
    public void sodiumIntel$drainOnUnload() {
        this.sodiumIntel$drainAsyncPending();
        this.sodiumIntel$bypassPacingRotates = Math.max(
                this.sodiumIntel$bypassPacingRotates, this.destructionQueues.size());
    }

    @Override
    public boolean sodiumIntel$drainPendingAsync() {
        return this.sodiumIntel$drainAsyncPending();
    }

    @Override
    public long sodiumIntel$pendingDeferredBytes() {
        return this.sodiumIntel$asyncDestroyer == null ? 0L : this.sodiumIntel$asyncDestroyer.pendingBytes();
    }

    @Override
    public DestructionPacingPolicy.AsyncBufferDestroyer.Snapshot sodiumIntel$snapshot() {
        return this.sodiumIntel$asyncDestroyer == null ? null : this.sodiumIntel$asyncDestroyer.snapshot();
    }

    @Unique
    private boolean sodiumIntel$drainAsyncPending() {
        if (this.sodiumIntel$asyncDestroyer == null || this.sodiumIntel$asyncDestroyer.isEmpty()) {
            return false;
        }
        long startNs = UniformBindingDiagnostics.ENABLED ? System.nanoTime() : 0L;
        this.sodiumIntel$asyncDestroyer.drainAndWait();
        if (UniformBindingDiagnostics.ENABLED) {
            IntelCompanion.LOGGER.info(
                    "SODIUMINTEL_DQ_DIAG event=async_drain_wait ms={}",
                    String.format(Locale.ROOT, "%.2f", (System.nanoTime() - startNs) / 1_000_000.0));
        }
        return true;
    }

    @Unique
    private DestructionPacingPolicy.AsyncBufferDestroyer<VulkanGpuBuffer.Direct> sodiumIntel$ensureAsyncDestroyer() {
        if (this.sodiumIntel$asyncDestroyer == null) {
            this.sodiumIntel$asyncDestroyer = new DestructionPacingPolicy.AsyncBufferDestroyer<>(
                    this::sodiumIntel$destroyDirectBufferOffThread,
                    error -> IntelCompanion.LOGGER.error(
                            "Async WDDM Vulkan buffer destruction failed; reverting to synchronous destruction", error),
                    "sodium-intel-wddm-destroy");
        }
        return this.sodiumIntel$asyncDestroyer;
    }

    @Unique
    private void sodiumIntel$destroyDirectBufferOffThread(VulkanGpuBuffer.Direct buffer) {
        if (!UniformBindingDiagnostics.ENABLED) {
            buffer.destroy();
            return;
        }
        long start = System.nanoTime();
        try {
            buffer.destroy();
        } finally {
            IntelCompanion.LOGGER.info("SODIUMINTEL_DQ_DIAG event=worker destroyNs={}", System.nanoTime() - start);
        }
    }
}
