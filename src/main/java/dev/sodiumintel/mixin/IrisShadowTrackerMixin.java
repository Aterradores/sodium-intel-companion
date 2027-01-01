package dev.sodiumintel.mixin;

import dev.sodiumintel.ShadowPassPolicy;
import net.irisshaders.iris.compat.dh.DHCompat;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.shadows.ShadowRenderer", remap = false)
abstract class IrisShadowTrackerMixin {
    @Shadow @Final private boolean shouldRenderDH;

    @Inject(method = "renderShadowPass", at = @At("HEAD"), require = 1)
    private void sodiumIntel$beginShadow(CallbackInfo ci) {
        ShadowPassPolicy.beginShadowPass();
    }

    @Inject(method = "copyPreTranslucentDepth", at = @At("RETURN"), require = 1)
    private void sodiumIntel$afterCopyPreTranslucentDepth(CallbackInfo ci) {
        ShadowPassPolicy.beginPostCopy(this.shouldRenderDH && DHCompat.hasRenderingEnabled());
    }

    @Inject(method = "renderShadowPass", at = @At("RETURN"), require = 1)
    private void sodiumIntel$endShadow(CallbackInfo ci) {
        ShadowPassPolicy.endShadowPass();
    }

    @Inject(method = "destroy", at = @At("TAIL"), require = 1)
    private void sodiumIntel$resetOnDestroy(CallbackInfo ci) {
        ShadowPassPolicy.reset();
    }
}
