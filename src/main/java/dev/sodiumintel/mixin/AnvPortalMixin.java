package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.sodiumintel.CompactPortalForest;
import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.IntelHardware;
import net.caffeinemc.mods.sodium.client.render.chunk.occlusion.RayOcclusionSectionTree;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.BaseBiForest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.Forest;
import net.caffeinemc.mods.sodium.client.render.chunk.tree.Tree;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import static dev.sodiumintel.DriverPlan.Feature.ANV_ASYNC_CULLING;

@Mixin(value = RayOcclusionSectionTree.class, remap = false)
abstract class AnvPortalMixin {
    @Unique private static boolean sodiumIntel$tracedPortal;
    @Unique private static final boolean SODIUMINTEL$TRACE_PORTAL = Boolean.getBoolean("sodiumintel.anv_trace");

    @WrapOperation(method = "<init>", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/caffeinemc/mods/sodium/client/render/chunk/occlusion/RayOcclusionSectionTree;"
                    + "createPortalTree(IIIFLnet/minecraft/world/level/Level;)"
                    + "Lnet/caffeinemc/mods/sodium/client/render/chunk/tree/Forest;"))
    private Forest<Tree> sodiumIntel$portal(int x, int y, int z, float distance, Level level,
                                             Operation<Forest<Tree>> original) {
        if (((Object) this).getClass() != RayOcclusionSectionTree.class || !IntelHardware.allows(ANV_ASYNC_CULLING)
                || !CompactPortalForest.supports(distance) || !BaseBiForest.checkApplicable(distance, level)) {
            return original.call(x, y, z, distance, level);
        }
        if (SODIUMINTEL$TRACE_PORTAL && !sodiumIntel$tracedPortal) {
            sodiumIntel$tracedPortal = true;
            IntelCompanion.LOGGER.info("ANV compact portal created distance={}", distance);
        }
        // Preserve the exact native type if a write needs the secondary tree.
        return new CompactPortalForest<>(x, y, z, distance, () -> original.call(x, y, z, distance, level));
    }
}
