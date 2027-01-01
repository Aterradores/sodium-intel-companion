package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.sodiumintel.PatrixSpriteLookup;
import net.fabricmc.fabric.api.client.renderer.v1.sprite.SpriteFinder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(targets = "me.pepperbell.continuity.client.model.CtmBlockStateModel$CtmQuadTransform", remap = false)
abstract class ContinuitySpriteMixin {
    @Unique private final PatrixSpriteLookup sodiumIntel$sprites = new PatrixSpriteLookup();

    @ModifyExpressionValue(method = "transformOnce", at = @At(value = "INVOKE",
            target = "Lme/pepperbell/continuity/client/util/RenderUtil;getSpriteFinder()Lnet/fabricmc/fabric/api/client/renderer/v1/sprite/SpriteFinder;"),
            require = 0)
    private SpriteFinder sodiumIntel$localFinder(SpriteFinder original) {
        return sodiumIntel$sprites.select(original);
    }
}
