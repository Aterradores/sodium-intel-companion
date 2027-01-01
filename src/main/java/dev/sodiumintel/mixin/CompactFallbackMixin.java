package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.sodiumintel.CompactFallbackForest;
import dev.sodiumintel.IntelHardware;
import static dev.sodiumintel.DriverPlan.Feature.COMPACT_FOREST;
import static dev.sodiumintel.DriverPlan.Feature.ANV_ASYNC_CULLING;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.TaskCollectingTree;
import net.caffeinemc.mods.sodium.client.render.chunk.occlusion.RayOcclusionSectionTree;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.FallbackVisibleChunkCollector;
import net.caffeinemc.mods.sodium.client.render.chunk.occlusion.SectionTree;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.BaseBiForest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.TraversableForest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.TraversableTree;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = SectionTree.class, remap = false)
abstract class CompactFallbackMixin {
    @Unique private static boolean sodiumIntel$reported, sodiumIntel$reportedAsync;
    @Unique private static final boolean SODIUMINTEL$TRACE = Boolean.getBoolean("sodiumintel.anv_trace");
    @WrapOperation(method = "<init>", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/tree/TraversableForest;"
                   + "createTraversableForest(IIIFLnet/minecraft/world/level/Level;)"
                   + "Lnet/caffeinemc/mods/sodium/client/render/chunk/tree/TraversableForest;"))
    private TraversableForest<TraversableTree> sodiumIntel$visibility(int x, int y, int z, float distance,
            Level level, Operation<TraversableForest<TraversableTree>> original) {
        Class<?> type = getClass();
        boolean fallback = type == FallbackVisibleChunkCollector.class && IntelHardware.cachedIntelVulkan(COMPACT_FOREST);
        // CullTask builds these three exact snapshots on its own worker. Read only the
        // immutable device permissions there. Never access the renderer on this thread.
        boolean async = (type == TaskCollectingTree.class || type == SectionTree.class || type == RayOcclusionSectionTree.class)
                && IntelHardware.allows(ANV_ASYNC_CULLING);
        if ((fallback || async) && CompactFallbackForest.supports(distance) && BaseBiForest.checkApplicable(distance, level)) {
            var forest = new CompactFallbackForest(x, y, z, distance, async);
            if (SODIUMINTEL$TRACE && async && !sodiumIntel$reportedAsync) {
                sodiumIntel$reportedAsync = true;
                dev.sodiumintel.IntelCompanion.LOGGER.info("ANV async visibility created distance={}", distance);
            }
            if (SODIUMINTEL$TRACE && fallback && !sodiumIntel$reported) {
                sodiumIntel$reported = true;
                dev.sodiumintel.IntelCompanion.LOGGER.info("ANV compact forest created distance={}", distance);
            }
            return forest;
        }
        return original.call(x, y, z, distance, level);
    }
}
