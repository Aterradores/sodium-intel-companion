package dev.sodiumintel.mixin;

import dev.sodiumintel.PatrixCtmIndex;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.Set;

@Pseudo
@Mixin(targets = "me.pepperbell.continuity.client.processor.BaseCachingPredicates", remap = false)
abstract class ContinuityPredicatesMixin implements PatrixCtmIndex.Source {
    @Shadow protected Set<Identifier> spriteIdSet;
    @Unique private boolean sodiumIntel$eligible;

    @Override
    public void sodiumIntel$markEligible() {
        sodiumIntel$eligible = true;
    }

    @Override
    public Set<Identifier> sodiumIntel$eligibleTiles() {
        return sodiumIntel$eligible ? spriteIdSet : null;
    }
}
