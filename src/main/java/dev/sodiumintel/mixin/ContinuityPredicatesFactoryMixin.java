package dev.sodiumintel.mixin;

import dev.sodiumintel.PatrixCtmIndex;
import dev.sodiumintel.PatrixSupport;
import me.pepperbell.continuity.api.client.CachingPredicates;
import me.pepperbell.continuity.client.processor.BaseCachingPredicates;
import me.pepperbell.continuity.client.properties.BaseCtmProperties;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.Function;

@Pseudo
@Mixin(targets = "me.pepperbell.continuity.client.processor.BaseCachingPredicates$Factory", remap = false)
abstract class ContinuityPredicatesFactoryMixin {
    @Inject(method = "createPredicates(Lme/pepperbell/continuity/client/properties/BaseCtmProperties;"
            + "Ljava/util/function/Function;)Lme/pepperbell/continuity/api/client/CachingPredicates;",
            at = @At("RETURN"), require = 0)
    private void sodiumIntel$rememberSource(BaseCtmProperties properties,
                                           Function<Identifier, TextureAtlasSprite> spriteGetter,
                                           CallbackInfoReturnable<CachingPredicates> cir) {
        CachingPredicates result = cir.getReturnValue();
        // Other factories and subclasses can implement affectsSprite with arbitrary logic.
        if (result instanceof PatrixCtmIndex.Source source && result.getClass() == BaseCachingPredicates.class
                && PatrixSupport.acceptsCtm(properties)) {
            source.sodiumIntel$markEligible();
        }
    }
}
