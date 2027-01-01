package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.sodiumintel.FrameCapture;
import dev.sodiumintel.IrisFrameProfiler.Kind;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.targets.RenderFramebuffer", remap = false)
abstract class IrisClearProfileMixin {
    @WrapMethod(method = "clear(Lorg/joml/Vector4f;I)V",
            remap = false, require = 1)
    private void sodiumIntel$profileClear(Vector4f color, int mask,
                                           Operation<Void> original) {
        var window = FrameCapture.irisFrame();
        if (window == null || !window.enter(Kind.CLEAR)) {
            original.call(color, mask);
            return;
        }
        long start = System.nanoTime();
        boolean success = false;
        try {
            original.call(color, mask);
            success = true;
        } finally {
            window.exit(Kind.CLEAR, System.nanoTime() - start, success);
        }
    }
}
