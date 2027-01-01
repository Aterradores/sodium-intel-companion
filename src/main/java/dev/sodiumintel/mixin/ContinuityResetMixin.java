package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.sodiumintel.PatrixCtmIndex;
import dev.sodiumintel.PatrixSpriteLookup;
import me.pepperbell.continuity.api.client.ProcessingDataKey;
import me.pepperbell.continuity.impl.client.ProcessingContextImpl;
import me.pepperbell.continuity.impl.client.ProcessingDataKeyRegistryImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "me.pepperbell.continuity.impl.client.ProcessingContextImpl", remap = false)
abstract class ContinuityResetMixin {
    @Shadow protected abstract <T> void resetData(ProcessingDataKey<T> key);
    @Unique private ProcessingDataKey<?>[] sodiumIntel$keys;
    @Unique private int sodiumIntel$registered = -1;

    // Continuity 3.0.1 has an append-only registry frozen at CLIENT_STARTED.
    // Snapshot just the reset keys on first use. Call the original per-key
    // method in the same order (including data left from earlier blocks).
    @WrapOperation(method = "reset()V", at = @At(value = "INVOKE",
            target = "Lme/pepperbell/continuity/impl/client/ProcessingContextImpl;resetData()V"), require = 0)
    private void sodiumIntel$resetKeys(ProcessingContextImpl self, Operation<Void> original) {
        if (!PatrixCtmIndex.active() || self.getClass() != ProcessingContextImpl.class || self != (Object) this) {
            original.call(self);
            return;
        }
        var registry = ProcessingDataKeyRegistryImpl.INSTANCE;
        int count = registry.getRegisteredAmount();
        if (sodiumIntel$registered != count) {
            sodiumIntel$keys = registry.getAllResettable().toArray(ProcessingDataKey<?>[]::new);
            sodiumIntel$registered = count;
        }
        for (ProcessingDataKey<?> key : sodiumIntel$keys) resetData(key);
        PatrixSpriteLookup.verifiedReset();
    }
}
