package dev.sodiumintel.mixin;

import dev.sodiumintel.GpuCapture;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.CompositeRenderer", remap = false)
abstract class GpuCompositeMixin {
    @Unique private final long[] sic$compositeTokens = new long[4];
    @Unique private int sic$compositeDepth;

    @Inject(method = "renderAll", at = @At("HEAD"))
    private void sic$open(CallbackInfo ci) {
        long token = GpuCapture.openScope("composite");
        if (sic$compositeDepth < sic$compositeTokens.length) sic$compositeTokens[sic$compositeDepth] = token;
        sic$compositeDepth++;
    }

    @Inject(method = "renderAll", at = @At("RETURN"))
    private void sic$close(CallbackInfo ci) {
        if (sic$compositeDepth <= 0) return;
        int idx = --sic$compositeDepth;
        long token = idx < sic$compositeTokens.length ? sic$compositeTokens[idx] : 0L;
        GpuCapture.closeScope("composite", token);
    }
}
