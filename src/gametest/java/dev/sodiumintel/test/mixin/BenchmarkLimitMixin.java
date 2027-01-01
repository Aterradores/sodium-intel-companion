package dev.sodiumintel.test.mixin;

import com.mojang.blaze3d.platform.FramerateLimitTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Fabric's automated window has no focus. Suppress the 30 FPS inactivity cap for both sides. */
@Mixin(FramerateLimitTracker.class)
abstract class BenchmarkLimitMixin {
    @Inject(method = "getFramerateLimit", at = @At("HEAD"), cancellable = true)
    private void benchmarkUncapped(CallbackInfoReturnable<Integer> cir) {
        if (System.getProperty("sodiumintel.anv_dir") != null) cir.setReturnValue(dev.sodiumintel.test.AnvBench.CAP);
    }
}
