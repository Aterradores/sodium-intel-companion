package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.sodiumintel.CompactFallbackForest;
import dev.sodiumintel.IntelHardware;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.FallbackVisibleChunkCollector;
import net.caffeinemc.mods.sodium.client.render.chunk.occlusion.SectionTree;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.BaseBiForest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.TraversableForest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.TraversableTree;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = SectionTree.class, remap = false)
abstract class CompactFallbackMixin {
    @WrapOperation(method = "<init>", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/tree/TraversableForest;"
                   + "createTraversableForest(IIIFLnet/minecraft/world/level/Level;)"
                   + "Lnet/caffeinemc/mods/sodium/client/render/chunk/tree/TraversableForest;"))
    private TraversableForest<TraversableTree> sodiumIntel$visibility(int x, int y, int z, float distance,
            Level level, Operation<TraversableForest<TraversableTree>> original) {
        if (((Object) this).getClass() == FallbackVisibleChunkCollector.class
                && IntelHardware.cachedIntelVulkan() && CompactFallbackForest.supports(distance)
                && BaseBiForest.checkApplicable(distance, level)) {
            return new CompactFallbackForest(x, y, z, distance);
        }
        return original.call(x, y, z, distance, level);
    }
}
