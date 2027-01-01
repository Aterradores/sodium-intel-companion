package dev.sodiumintel.test.mixin;

import dev.sodiumintel.test.FrameProbe;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DebugScreenOverlay.class)
abstract class BenchmarkFramesMixin {
    @Inject(method = "logFrameDuration(J)V", at = @At("RETURN"))
    private void benchmarkFrame(long duration, CallbackInfo ci) {
        FrameProbe.frame();
    }
}
