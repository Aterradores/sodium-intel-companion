package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.GpuSampler;
import dev.sodiumintel.GpuCapture;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import net.caffeinemc.mods.sodium.client.util.FogParameters;
import net.minecraft.client.renderer.oit.OitStage;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(targets = "net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer", remap = false)
abstract class GpuLayerMixin {
    @WrapMethod(method = "renderLayer")
    private void sic$scopeLayer(ChunkRenderMatrices m, TerrainRenderPass p, double x, double y, double z,
                                FogParameters fog, GpuSampler sampler, RenderPass pass, OitStage stage,
                                Operation<Void> original) {
        String label = p.isTranslucent() ? "translucent" : p.supportsFragmentDiscard() ? "cutout" : "solid";
        long token = GpuCapture.openScope(label);
        try {
            original.call(m, p, x, y, z, fog, sampler, pass, stage);
        } finally {
            GpuCapture.closeScope(label, token);
        }
    }
}
