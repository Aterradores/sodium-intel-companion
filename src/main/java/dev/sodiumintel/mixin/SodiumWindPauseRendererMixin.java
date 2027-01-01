package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.sodiumintel.IrisProjectionBridge;
import dev.sodiumintel.RegionStaticBatchAccess;
import dev.sodiumintel.ShadowPassPolicy;
import dev.sodiumintel.WindPausePolicy;
import net.caffeinemc.mods.sodium.client.gpu.device.batch.MultiDrawBatch;
import net.caffeinemc.mods.sodium.client.gpu.device.context.DrawContext;
import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.LocalSectionIndex;
import net.caffeinemc.mods.sodium.client.render.chunk.SharedQuadIndexBuffer;
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataStorage;
import net.caffeinemc.mods.sodium.client.render.chunk.data.SectionRenderDataUnsafe;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderList;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderListIterable;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform;
import net.caffeinemc.mods.sodium.client.util.iterator.ByteIterator;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Per-section zoom-aware hardware wind dead-zone classifier and pipeline switcher inside
 * Sodium's {@link DefaultChunkRenderer}.
 *
 * <p>Only splits a {@link RenderRegion}'s draw commands when the region straddles the
 * {@link WindPausePolicy#effectiveRadius()} frontier ({@code MIXED}). Regions fully inside or
 * fully outside emit a single normal batch with zero split overhead and zero extra geometry memory.
 */
@Mixin(value = DefaultChunkRenderer.class, remap = false)
abstract class SodiumWindPauseRendererMixin {
    @Shadow @Final private DrawContext drawContext;
    @Shadow @Final private SharedQuadIndexBuffer sharedIndexBuffer;

    @Invoker("getVisibleFaces")
    private static int sodiumIntel$getVisibleFaces(int camX, int camY, int camZ, int secX, int secY, int secZ) {
        throw new AssertionError();
    }

    @Invoker("addLocalIndexedDrawCommands")
    private static void sodiumIntel$addLocalIndexedDrawCommands(MultiDrawBatch batch, long ptr, int sliceMask) {
        throw new AssertionError();
    }

    @Invoker("addSharedIndexedDrawCommands")
    private static void sodiumIntel$addSharedIndexedDrawCommands(MultiDrawBatch batch, long ptr, int sliceMask) {
        throw new AssertionError();
    }

    @Inject(method = "prepare", at = @At("HEAD"), require = 1)
    private void sodiumIntel$updateWindPauseFrame(
            ChunkRenderListIterable lists,
            CameraTransform camera,
            boolean translucentSorting,
            CallbackInfo ci) {
        if (!WindPausePolicy.isPackReady()) return;
        // Shadow pass shares the player's camera position and zoom-aware effectiveRadius
        // captured during main terrain preparation so foliage and shadows stay 100% synchronized.
        if (!ShadowPassPolicy.inShadowPass() && camera != null) {
            float projM11 = IrisProjectionBridge.currentProjectionM11();
            WindPausePolicy.updateFrame(
                    projM11,
                    camera.intX + (double) camera.fracX,
                    camera.intY + (double) camera.fracY,
                    camera.intZ + (double) camera.fracZ);
        }
    }

    @WrapOperation(
            method = "prepare",
            at = @At(value = "INVOKE",
                    target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/region/RenderRegion;getCachedBatch("
                            + "Lnet/caffeinemc/mods/sodium/client/render/chunk/terrain/TerrainRenderPass;)"
                            + "Lnet/caffeinemc/mods/sodium/client/gpu/device/batch/MultiDrawBatch;"),
            require = 1)
    private MultiDrawBatch sodiumIntel$invalidateCachedBatchOnZoomOrZoneChange(
            RenderRegion region,
            TerrainRenderPass pass,
            Operation<MultiDrawBatch> original) {
        MultiDrawBatch batch = original.call(region, pass);
        if (pass.isTranslucent() || !WindPausePolicy.isActiveForPass(false)) {
            return batch;
        }
        int passIdx = DefaultTerrainRenderPasses.getPassIndex(pass);
        RegionStaticBatchAccess access = (RegionStaticBatchAccess) (Object) region;
        int curGen = WindPausePolicy.stateGeneration();
        if (access.sodiumIntel$getWindGeneration(passIdx) != curGen) {
            byte prevZone = access.sodiumIntel$getWindZone(passIdx);
            WindPausePolicy.Zone curZone = WindPausePolicy.classifyRegion(
                    region.getOriginX(), region.getOriginY(), region.getOriginZ());
            byte desiredZone = switch (curZone) {
                case ALL_WIND -> RegionStaticBatchAccess.ZONE_ALL_WIND;
                case ALL_STATIC -> RegionStaticBatchAccess.ZONE_ALL_STATIC;
                case MIXED -> RegionStaticBatchAccess.ZONE_MIXED;
            };
            access.sodiumIntel$setWindGeneration(passIdx, curGen);
            if (prevZone == RegionStaticBatchAccess.ZONE_MIXED || desiredZone == RegionStaticBatchAccess.ZONE_MIXED) {
                // Frontier region or zoom/movement crossed frontier: force instant 1-frame re-partition.
                batch.clear();
                access.sodiumIntel$clearStaticBatch(pass);
            } else if (prevZone != desiredZone) {
                // Pure ALL_WIND <-> ALL_STATIC flip: zero batch rebuild needed, just update zone!
                access.sodiumIntel$setWindZone(passIdx, desiredZone);
                access.sodiumIntel$clearStaticBatch(pass);
            }
        }
        return batch;
    }

    @WrapOperation(
            method = "prepare",
            at = @At(value = "INVOKE",
                    target = "Lnet/caffeinemc/mods/sodium/client/gpu/device/batch/MultiDrawBatch;prepare("
                            + "Lnet/caffeinemc/mods/sodium/client/gpu/device/context/DrawContext;)V"),
            require = 1)
    private void sodiumIntel$prepareStaticBatchForMixedRegion(
            MultiDrawBatch primaryBatch,
            DrawContext ctx,
            Operation<Void> original,
            @Local RenderRegion region,
            @Local TerrainRenderPass pass) {
        original.call(primaryBatch, ctx);
        if (pass.isTranslucent() || !WindPausePolicy.isActiveForPass(false)) return;
        RegionStaticBatchAccess access = (RegionStaticBatchAccess) (Object) region;
        if (access.sodiumIntel$getWindZone(DefaultTerrainRenderPasses.getPassIndex(pass)) == RegionStaticBatchAccess.ZONE_MIXED) {
            MultiDrawBatch staticBatch = access.sodiumIntel$getStaticBatch(pass);
            if (staticBatch != null && !staticBatch.isEmpty()) {
                staticBatch.prepare(ctx);
            }
        }
    }

    @WrapOperation(
            method = "prepare",
            at = @At(value = "INVOKE",
                    target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/DefaultChunkRenderer;fillCommandBuffer("
                            + "Lnet/caffeinemc/mods/sodium/client/gpu/device/batch/MultiDrawBatch;"
                            + "Lnet/caffeinemc/mods/sodium/client/render/chunk/region/RenderRegion;"
                            + "Lnet/caffeinemc/mods/sodium/client/render/chunk/data/SectionRenderDataStorage;"
                            + "Lnet/caffeinemc/mods/sodium/client/render/chunk/lists/ChunkRenderList;"
                            + "Lnet/caffeinemc/mods/sodium/client/render/viewport/CameraTransform;"
                            + "Lnet/caffeinemc/mods/sodium/client/render/chunk/terrain/TerrainRenderPass;ZZ)V"),
            require = 1)
    private void sodiumIntel$partitionRegionByWindZone(
            MultiDrawBatch windBatch,
            RenderRegion region,
            SectionRenderDataStorage storage,
            ChunkRenderList renderList,
            CameraTransform camera,
            TerrainRenderPass pass,
            boolean useBlockFaceCulling,
            boolean useLocalIndex,
            Operation<Void> original) {
        int passIdx = DefaultTerrainRenderPasses.getPassIndex(pass);
        RegionStaticBatchAccess access = (RegionStaticBatchAccess) (Object) region;
        if (!WindPausePolicy.isActiveForPass(pass.isTranslucent())) {
            access.sodiumIntel$setWindZone(passIdx, RegionStaticBatchAccess.ZONE_ALL_WIND);
            access.sodiumIntel$clearStaticBatch(pass);
            original.call(windBatch, region, storage, renderList, camera, pass, useBlockFaceCulling, useLocalIndex);
            return;
        }

        WindPausePolicy.Zone zone = WindPausePolicy.classifyRegion(
                region.getOriginX(), region.getOriginY(), region.getOriginZ());
        if (zone == WindPausePolicy.Zone.ALL_WIND) {
            access.sodiumIntel$setWindZone(passIdx, RegionStaticBatchAccess.ZONE_ALL_WIND);
            access.sodiumIntel$clearStaticBatch(pass);
            original.call(windBatch, region, storage, renderList, camera, pass, useBlockFaceCulling, useLocalIndex);
            return;
        }
        if (zone == WindPausePolicy.Zone.ALL_STATIC) {
            access.sodiumIntel$setWindZone(passIdx, RegionStaticBatchAccess.ZONE_ALL_STATIC);
            access.sodiumIntel$clearStaticBatch(pass);
            original.call(windBatch, region, storage, renderList, camera, pass, useBlockFaceCulling, useLocalIndex);
            return;
        }

        // MIXED frontier region: classify each visible 16x16x16 section by exact min-AABB distance.
        MultiDrawBatch staticBatch = access.sodiumIntel$getOrCreateStaticBatch(pass);
        staticBatch.clear();
        windBatch.isFilled = true;
        staticBatch.isFilled = true;

        ByteIterator it = renderList.sectionsWithGeometryIterator(false);
        if (it == null) {
            access.sodiumIntel$setWindZone(passIdx, RegionStaticBatchAccess.ZONE_ALL_WIND);
            return;
        }

        int regChunkX = region.getChunkX();
        int regChunkY = region.getChunkY();
        int regChunkZ = region.getChunkZ();
        while (it.hasNext()) {
            int localIdx = it.nextByteAsInt();
            long ptr = storage.getDataPointer(localIdx);
            int secX = regChunkX + LocalSectionIndex.unpackX(localIdx);
            int secY = regChunkY + LocalSectionIndex.unpackY(localIdx);
            int secZ = regChunkZ + LocalSectionIndex.unpackZ(localIdx);
            int sliceMask = useBlockFaceCulling
                    ? sodiumIntel$getVisibleFaces(camera.intX, camera.intY, camera.intZ, secX, secY, secZ)
                    : ModelQuadFacing.ALL;
            sliceMask &= SectionRenderDataUnsafe.getSliceMask(ptr);
            if (sliceMask == 0) continue;

            boolean isStatic = WindPausePolicy.isSectionStatic(secX << 4, secY << 4, secZ << 4);
            MultiDrawBatch target = isStatic ? staticBatch : windBatch;
            if (useLocalIndex && SectionRenderDataUnsafe.isLocalIndex(ptr)) {
                sodiumIntel$addLocalIndexedDrawCommands(target, ptr, sliceMask);
            } else {
                sodiumIntel$addSharedIndexedDrawCommands(target, ptr, sliceMask);
            }
        }

        if (staticBatch.isEmpty()) {
            access.sodiumIntel$setWindZone(passIdx, RegionStaticBatchAccess.ZONE_ALL_WIND);
            return;
        }
        if (windBatch.isEmpty()) {
            // Promote to ALL_STATIC inside the primary cachedBatch so render()'s batch.isEmpty()
            // check never skips this region.
            staticBatch.clear();
            access.sodiumIntel$setWindZone(passIdx, RegionStaticBatchAccess.ZONE_ALL_STATIC);
            original.call(windBatch, region, storage, renderList, camera, pass, useBlockFaceCulling, useLocalIndex);
            return;
        }

        access.sodiumIntel$setWindZone(passIdx, RegionStaticBatchAccess.ZONE_MIXED);
        access.sodiumIntel$setWindGeneration(passIdx, WindPausePolicy.stateGeneration());
        if (!useLocalIndex) {
            this.sharedIndexBuffer.ensureCapacity(staticBatch.getMaxElementCount());
        }
    }

    @WrapOperation(
            method = "render",
            at = @At(value = "INVOKE",
                    target = "Lnet/caffeinemc/mods/sodium/client/gpu/device/batch/MultiDrawBatch;draw("
                            + "Lnet/caffeinemc/mods/sodium/client/gpu/device/context/DrawContext;)V"),
            require = 1)
    private void sodiumIntel$drawWithWindZonePipeline(
            MultiDrawBatch primaryBatch,
            DrawContext ctx,
            Operation<Void> original,
            @Local(argsOnly = true) TerrainRenderPass pass,
            @Local RenderRegion region) {
        if (!WindPausePolicy.isActiveForPass(pass.isTranslucent())) {
            original.call(primaryBatch, ctx);
            return;
        }
        RegionStaticBatchAccess access = (RegionStaticBatchAccess) (Object) region;
        byte zone = access.sodiumIntel$getWindZone(DefaultTerrainRenderPasses.getPassIndex(pass));
        if (zone == RegionStaticBatchAccess.ZONE_ALL_STATIC) {
            WindPausePolicy.beginStaticZone();
            try {
                original.call(primaryBatch, ctx);
            } finally {
                WindPausePolicy.endStaticZone();
            }
            return;
        }
        original.call(primaryBatch, ctx);
        if (zone == RegionStaticBatchAccess.ZONE_MIXED) {
            MultiDrawBatch staticBatch = access.sodiumIntel$getStaticBatch(pass);
            if (staticBatch != null && !staticBatch.isEmpty()) {
                WindPausePolicy.beginStaticZone();
                try {
                    staticBatch.draw(ctx);
                } finally {
                    WindPausePolicy.endStaticZone();
                }
            }
        }
    }
}
