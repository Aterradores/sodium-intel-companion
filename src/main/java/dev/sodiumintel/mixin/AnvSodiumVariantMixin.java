package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.sodiumintel.AnvSodiumShader;
import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.IntelHardware;
import net.caffeinemc.mods.sodium.client.render.chunk.ShaderChunkRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.TextureFilteringMethod;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

import static dev.sodiumintel.DriverPlan.Feature.ANV_SODIUM_TERRAIN;

/** Extend Sodium's own pipeline key with the same RGSS switch used by UniformBufferManager. */
@Mixin(value = ShaderChunkRenderer.class, remap = false)
abstract class AnvSodiumVariantMixin {
    // The caches and lastCompilationParameters are static and owned by the render thread.
    @Unique private static boolean sodiumIntel$nonRgss;

    @ModifyExpressionValue(method = "compileProgram", at = @At(value = "INVOKE",
            target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/ShaderChunkRenderer$ShaderCompilationParameters;equals(Ljava/lang/Object;)Z"))
    private boolean sodiumIntel$filterChanged(boolean same) {
        boolean specialize = IntelHardware.cachedIntelVulkan(ANV_SODIUM_TERRAIN)
                && Minecraft.getInstance().options.textureFiltering().get() != TextureFilteringMethod.RGSS;
        if (specialize == sodiumIntel$nonRgss) return same;
        sodiumIntel$nonRgss = specialize;
        if (Boolean.getBoolean("sodiumintel.anv_trace"))
            IntelCompanion.LOGGER.info("ANV Sodium filter specialization={}", specialize);
        // Let Sodium invalidate both regular and OIT caches using its normal code path.
        return false;
    }

    @ModifyReturnValue(method = "createShaderConstants", at = @At("RETURN"))
    private static List<String> sodiumIntel$chooseFilter(List<String> defines) {
        if (sodiumIntel$nonRgss) {
            defines.add(AnvSodiumShader.DEFINE);
            if (Boolean.getBoolean("sodiumintel.anv_trace"))
                IntelCompanion.LOGGER.info("ANV Sodium terrain applied (0.9.4, non-RGSS)");
        }
        return defines;
    }
}
