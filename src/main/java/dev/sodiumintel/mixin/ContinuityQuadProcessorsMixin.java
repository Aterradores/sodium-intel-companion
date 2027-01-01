package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import dev.sodiumintel.DriverPlan;
import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.IntelHardware;
import dev.sodiumintel.PatrixCtmIndex;
import me.pepperbell.continuity.client.model.QuadProcessors.ProcessorHolder;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Pseudo
@Mixin(targets = "me.pepperbell.continuity.client.model.QuadProcessors", remap = false)
abstract class ContinuityQuadProcessorsMixin {
    @Shadow private static ProcessorHolder[] processorHolders;
    @Unique private static volatile PatrixCtmIndex<ProcessorHolder> sodiumIntel$index;

    @Inject(method = "reload(Ljava/util/List;)V", at = @At("RETURN"), require = 0)
    private static void sodiumIntel$indexCtm(List<ProcessorHolder> holders, CallbackInfo ci) {
        ProcessorHolder[] rules = processorHolders;
        var index = PatrixCtmIndex.reload(rules,
                holder -> holder.predicates() instanceof PatrixCtmIndex.Source source
                        ? source.sodiumIntel$eligibleTiles() : null,
                IntelHardware.currentAllows(DriverPlan.Feature.ANV_PATRIX_CTM),
                Boolean.getBoolean("sodiumintel.anv_trace"));
        sodiumIntel$index = index;
        if (index != null) {
            IntelCompanion.LOGGER.info("Patrix CTM indexed {} of {} rules for {} sprites",
                    index.indexedRules(), rules.length, index.spriteCount());
        }
    }

    // Keep Continuity's block-state predicates, sprite predicates, multipass checks and cache unchanged.
    @ModifyExpressionValue(method = "computeSlice", at = @At(value = "FIELD",
            target = "Lme/pepperbell/continuity/client/model/QuadProcessors;processorHolders:"
                    + "[Lme/pepperbell/continuity/client/model/QuadProcessors$ProcessorHolder;"), require = 0)
    private static ProcessorHolder[] sodiumIntel$selectCtm(ProcessorHolder[] rules, BlockState state,
                                                           TextureAtlasSprite sprite) {
        var index = sodiumIntel$index;
        return index == null || sprite == null ? rules : index.candidates(rules, sprite.contents().name());
    }
}
