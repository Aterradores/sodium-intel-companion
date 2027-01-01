package dev.sodiumintel.mixin;

import dev.sodiumintel.FrameCapture;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = RenderSectionManager.class, remap = false)
abstract class TerrainUploadCaptureMixin {
    @Unique private long sodiumIntel$uploadStarted;

    @Inject(method = "processChunkBuildResults", at = @At(value = "INVOKE", target =
            "Lnet/caffeinemc/mods/sodium/client/render/chunk/region/RenderRegionManager;uploadResults("
                    + "Ljava/util/Collection;Lnet/caffeinemc/mods/sodium/client/render/chunk/UniformBufferManager;)V"))
    private void sodiumIntel$startUploadSample(CallbackInfoReturnable<Integer> callback) {
        this.sodiumIntel$uploadStarted = FrameCapture.isActive() ? System.nanoTime() : 0;
    }

    @Inject(method = "processChunkBuildResults", at = @At(value = "INVOKE", shift = At.Shift.AFTER, target =
            "Lnet/caffeinemc/mods/sodium/client/render/chunk/region/RenderRegionManager;uploadResults("
                    + "Ljava/util/Collection;Lnet/caffeinemc/mods/sodium/client/render/chunk/UniformBufferManager;)V"))
    private void sodiumIntel$endUploadSample(CallbackInfoReturnable<Integer> callback) {
        if (this.sodiumIntel$uploadStarted != 0) {
            FrameCapture.noteUploadTime(System.nanoTime() - this.sodiumIntel$uploadStarted);
        }
    }
}
