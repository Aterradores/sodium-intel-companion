package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.sodiumintel.AnvSodiumShader;
import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.IntelHardware;
import net.minecraft.client.renderer.ShaderManager;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import static dev.sodiumintel.DriverPlan.Feature.ANV_SODIUM_TERRAIN;

/** Substitute only the audited resources, before the resource reload caches the source. */
@Mixin(ShaderManager.class)
abstract class AnvSodiumShaderMixin {
    @ModifyExpressionValue(method = {"loadShader", "loadInclude"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/packs/resources/Resource;readAllAsString()Ljava/lang/String;"), require = 0)
    private static String sodiumIntel$terrain(String source, @Local(argsOnly = true) Identifier location) {
        if (!location.getNamespace().equals("sodium")
                || (!location.getPath().equals(AnvSodiumShader.FRAGMENT) && !location.getPath().equals(AnvSodiumShader.FOG)))
            return source;
        var device = RenderSystem.tryGetDevice();
        if (device == null || !IntelHardware.allows(device, ANV_SODIUM_TERRAIN)) return source;
        String result = AnvSodiumShader.optimize(location.getPath(), source);
        if (result != source && Boolean.getBoolean("sodiumintel.anv_trace"))
            IntelCompanion.LOGGER.info("ANV Sodium resource verified {}", location);
        return result;
    }
}
