package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.sodiumintel.FaceCullingCache;
import dev.sodiumintel.IntelHardware;
import net.caffeinemc.mods.sodium.client.gpu.device.batch.MultiDrawBatch;
import net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderList;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderListIterable;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = DefaultChunkRenderer.class, remap = false)
abstract class TerrainFaceCacheMixin {
    @Unique private boolean sodiumIntel$checkFaceKeys;
    @Unique private static final boolean SODIUMINTEL$TRACE = Boolean.getBoolean("sodiumintel.anv_trace");
    @Unique private boolean sodiumIntel$reported;

    @Inject(method = "prepare", at = @At("HEAD"))
    private void sodiumIntel$selectFaceCacheFix(ChunkRenderListIterable lists, CameraTransform camera,
                                              boolean indexed, CallbackInfo callback) {
        sodiumIntel$checkFaceKeys = IntelHardware.currentAllows(dev.sodiumintel.DriverPlan.Feature.FACE_CULLING_CACHE);
    }

    @WrapOperation(method = "prepare", at = @At(value = "INVOKE", target =
            "Lnet/caffeinemc/mods/sodium/client/render/chunk/region/RenderRegion;getCachedBatch("
                    + "Lnet/caffeinemc/mods/sodium/client/render/chunk/terrain/TerrainRenderPass;)"
                    + "Lnet/caffeinemc/mods/sodium/client/gpu/device/batch/MultiDrawBatch;"))
    private MultiDrawBatch sodiumIntel$invalidateChangedFaceMasks(RenderRegion region, TerrainRenderPass pass,
            Operation<MultiDrawBatch> original, @Local ChunkRenderList renderList,
            @Local(argsOnly = true) CameraTransform camera,
            @Local(name = "useBlockFaceCulling") boolean useBlockFaceCulling) {
        if (sodiumIntel$checkFaceKeys && useBlockFaceCulling && ((FaceCullingCache) renderList)
                .sodiumIntel$updateFaceKey(camera.intX, camera.intY, camera.intZ)) {
            // This clears the active scope's batches. Iris keeps separate regular/shadow maps;
            // its all-scope invalidation is reserved for geometry changes. Never clear prepared
            // regular commands while preparing a shadow scope, which disables face culling.
            region.clearAllCachedBatches();
        }
        if (SODIUMINTEL$TRACE && !sodiumIntel$reported && sodiumIntel$checkFaceKeys && useBlockFaceCulling) {
            sodiumIntel$reported = true;
            dev.sodiumintel.IntelCompanion.LOGGER.info("ANV face key checked");
        }
        return original.call(region, pass);
    }
}
