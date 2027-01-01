package dev.sodiumintel.mixin;

import dev.sodiumintel.DrawUniformAudit;
import dev.sodiumintel.DrawUniformPlan;
import dev.sodiumintel.IntelHardware;
import static dev.sodiumintel.DriverPlan.Feature.DRAW_UNIFORMS;
import net.irisshaders.iris.layer.GbufferPrograms;
import net.irisshaders.iris.pbr.TextureTracker;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.uniforms.buffer.DrawUniforms;
import org.joml.Vector2i;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import static dev.sodiumintel.DrawUniformPlan.*;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.CommonUniforms", remap = false)
abstract class IrisDrawUniformMixin {
    @Shadow private static Vector2i getAtlasSize() { throw new AssertionError(); }

    @Inject(method = "writeDrawUniforms", at = @At("HEAD"), cancellable = true)
    private static void sodiumIntel$writeActiveUniforms(DrawUniforms u, CallbackInfo ci) {
        if (!IntelHardware.cachedIntelVulkan(DRAW_UNIFORMS) || u == null || u.getClass() != DrawUniforms.class
                || !(u instanceof DrawUniformPlan plan)) return;
        int mask = plan.sodiumIntel$drawMask();
        if (mask == ALL) return;

        if (DrawUniformAudit.ENABLED) DrawUniformAudit.start(plan.sodiumIntel$auditData());
        var tracker = TextureTracker.INSTANCE;
        var texture = tracker.getBoundTexture();
        var state = CapturedRenderingState.INSTANCE;
        if ((mask & ATLAS) != 0) {
            var atlas = getAtlasSize();
            u.set2i("atlasSize", atlas.x, atlas.y);
        }
        if ((mask & ENTITY) != 0) u.set1i("entityId", state.getCurrentRenderedEntity());
        if ((mask & (ALPHA | REFERENCE)) != 0) {
            float alpha = state.getCurrentAlphaTest();
            if ((mask & ALPHA) != 0) u.set1f("iris_currentAlphaTest", alpha);
            if ((mask & REFERENCE) != 0) u.set1f("alphaTestRef", alpha);
        }
        if ((mask & STAGE) != 0) u.set1i("renderStage", GbufferPrograms.getCurrentPhase().ordinal());
        // identity() assigns IDs, so its side effect matters even for an empty layout.
        int textureId = tracker.identity(texture);
        if ((mask & ID) != 0) u.set1i("gtextureId", textureId);
        if ((mask & SIZE) != 0) u.set2i("gtextureSize",
                texture == null ? 0 : texture.getWidth(0), texture == null ? 0 : texture.getHeight(0));
        if ((mask & BLEND) != 0) {
            var blend = state.getBlendFunction();
            u.set4i("blendFunc", blend.x, blend.y, blend.z, blend.w);
        }
        if (DrawUniformAudit.ENABLED) DrawUniformAudit.snapshot(mask, plan.sodiumIntel$auditData());
        else ci.cancel();
    }

    @Inject(method = "writeDrawUniforms", at = @At("RETURN"))
    private static void sodiumIntel$verify(DrawUniforms u, CallbackInfo ci) {
        if (DrawUniformAudit.ENABLED && DrawUniformAudit.pending()) DrawUniformAudit.check(u.pushConstants());
    }
}
