package dev.sodiumintel.mixin;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.sodiumintel.AttachmentViews;
import dev.sodiumintel.CpuAudit;
import dev.sodiumintel.IntelHardware;
import static dev.sodiumintel.DriverPlan.Feature.IRIS_VIEWS;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.function.Supplier;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.targets.RenderFramebuffer", remap = false)
abstract class IrisColorViewsMixin {
    @Shadow @Final private Int2ObjectMap<Supplier<GpuTextureView>> attachments;
    @Shadow private int[] drawBuffers;

    // The framebuffer's own validity check must run before touching suppliers.
    @Inject(method = "getColorViews", require = 0, cancellable = true,
            at = @At(value = "INVOKE", shift = At.Shift.AFTER,
                    target = "Lnet/irisshaders/iris/targets/RenderFramebuffer;checkValid()V"))
    private void sodiumIntel$colorSnapshot(CallbackInfoReturnable<List<GpuTextureView>> cir) {
        if (!IntelHardware.cachedIntelVulkan(IRIS_VIEWS)) return;
        var result = AttachmentViews.snapshot(drawBuffers, attachments);
        if (CpuAudit.ENABLED) CpuAudit.colorSnapshot(result.size());
        cir.setReturnValue(result);
    }
}
