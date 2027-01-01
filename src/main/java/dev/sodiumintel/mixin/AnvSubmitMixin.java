package dev.sodiumintel.mixin;

import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import dev.sodiumintel.AnvFramePacer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe only the existing blocking wait in submit(), never staging polls or other fences. */
@Mixin(value = VulkanCommandEncoder.class, remap = false)
abstract class AnvSubmitMixin {
    @Unique private long sodiumIntel$waitStart;

    @Inject(method = "submit", at = @At(value = "INVOKE",
            target = "Lcom/mojang/renderpearl/backend/vulkan/VulkanCommandEncoder;awaitSubmitCompletion(JJ)Z"))
    private void sodiumIntel$startWait(CallbackInfo ci) {
        sodiumIntel$waitStart = System.nanoTime();
    }

    @Inject(method = "submit", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lcom/mojang/renderpearl/backend/vulkan/VulkanCommandEncoder;awaitSubmitCompletion(JJ)Z"))
    private void sodiumIntel$finishWait(CallbackInfo ci) {
        AnvFramePacer.submitted(sodiumIntel$waitStart, System.nanoTime());
    }
}
