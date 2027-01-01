package dev.sodiumintel.mixin;

import dev.sodiumintel.GpuCapture;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.shadows.ShadowRenderer", remap = false)
abstract class GpuShadowMixin {
    @Unique private final long[] sic$shadowTokens = new long[4];
    @Unique private int sic$shadowDepth;

    @Inject(method = "renderShadows", at = @At("HEAD"))
    private void sic$open(CallbackInfo ci) {
        long token = GpuCapture.openScope("shadow");
        if (sic$shadowDepth < sic$shadowTokens.length) sic$shadowTokens[sic$shadowDepth] = token;
        sic$shadowDepth++;
    }

    @Inject(method = "renderShadows", at = @At("RETURN"))
    private void sic$close(CallbackInfo ci) {
        if (sic$shadowDepth <= 0) return;
        int idx = --sic$shadowDepth;
        long token = idx < sic$shadowTokens.length ? sic$shadowTokens[idx] : 0L;
        GpuCapture.closeScope("shadow", token);
    }
}
