package dev.sodiumintel.test.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.sodiumintel.test.FrameProbe;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Read the actual argument of the world draw in the optional motion test. */
@Mixin(LevelRenderer.class)
abstract class BenchmarkCameraMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private void onWorldDraw(CallbackInfo ci, @Local(argsOnly = true) CameraRenderState state) {
        FrameProbe.drawing(state.yRot);
    }
}
