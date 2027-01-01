package dev.sodiumintel.mixin;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuSampler;
import dev.sodiumintel.CutoutPrepassPolicy;
import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.ShadowPassPolicy;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderListIterable;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.minecraft.client.renderer.oit.OitStage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replays main-pass CUTOUT terrain batches as a two-phase depth-prepass + {@code EQUAL}-depth shading
 * sequence inside the same Vulkan render pass when a heavy compatible shaderpack has prepared its
 * CUTOUT prepass pipeline variants.
 *
 * <p>Eliminates fragment-shader overdraw across overlapping foliage layers while preserving
 * bit-exact vertex positions (same vertex SPIR-V) and exact alpha-test discard behavior.
 */
@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.chunk.DefaultChunkRenderer", remap = false)
abstract class SodiumCutoutPrepassMixin {
    @Shadow @Final private boolean[] shouldDraw;

    @Shadow
    public abstract void render(
            ChunkRenderMatrices matrices,
            ChunkRenderListIterable lists,
            TerrainRenderPass pass,
            CameraTransform camera,
            FogParameters fog,
            boolean useBlockFaceCulling,
            RenderPass renderPass,
            GpuSampler sampler,
            GpuBufferSlice globals,
            GpuBuffer sectionTimeInfo,
            OitStage oitStage);

    @org.spongepowered.asm.mixin.Unique private static int sodiumIntel$execCount;

    @Inject(method = "render", at = @At("HEAD"), cancellable = true, require = 1)
    private void sodiumIntel$twoPassCutoutPrepass(
            ChunkRenderMatrices matrices,
            ChunkRenderListIterable lists,
            TerrainRenderPass pass,
            CameraTransform camera,
            FogParameters fog,
            boolean useBlockFaceCulling,
            RenderPass renderPass,
            GpuSampler sampler,
            GpuBufferSlice globals,
            GpuBuffer sectionTimeInfo,
            OitStage oitStage,
            CallbackInfo ci) {
        if (!CutoutPrepassPolicy.canRunMainCutoutPrepass(
                pass.isTranslucent(), pass.supportsFragmentDiscard(), ShadowPassPolicy.inShadowPass())) {
            return;
        }
        if (!this.shouldDraw[DefaultTerrainRenderPasses.getPassIndex(pass)]) {
            return;
        }
        int count = ++sodiumIntel$execCount;
        if (count == 1 || count == 60) {
            IntelCompanion.LOGGER.info("CUTOUT two-pass depth prepass active (frame={}, shadowTex0Equals1={}, hooksApplied={})",
                    count, ShadowPassPolicy.shadowTex0Equals1(), ShadowPassPolicy.allShadowTrackerHooksApplied());
        }
        try {
            CutoutPrepassPolicy.beginPrepass();
            this.render(matrices, lists, pass, camera, fog, useBlockFaceCulling, renderPass, sampler, globals, sectionTimeInfo, oitStage);
            CutoutPrepassPolicy.beginEqualShade();
            this.render(matrices, lists, pass, camera, fog, useBlockFaceCulling, renderPass, sampler, globals, sectionTimeInfo, oitStage);
        } finally {
            CutoutPrepassPolicy.end();
        }
        ci.cancel();
    }
}
