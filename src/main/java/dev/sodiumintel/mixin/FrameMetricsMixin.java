package dev.sodiumintel.mixin;

import dev.sodiumintel.FrameCapture;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(DebugScreenOverlay.class)
abstract class FrameMetricsMixin {
    @Inject(method = "logFrameDuration(J)V", at = @At("RETURN"))
    private void sodiumIntel$recordFrame(long duration, CallbackInfo callback) {
        if (dev.sodiumintel.GpuCapture.ENABLED) dev.sodiumintel.GpuCapture.frame(duration);
        FrameCapture.endFrame(duration);
    }
}
