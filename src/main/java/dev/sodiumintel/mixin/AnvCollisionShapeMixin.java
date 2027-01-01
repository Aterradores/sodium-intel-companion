package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.sodiumintel.IntelHardware;
import dev.sodiumintel.DriverPlan.Feature;
import net.minecraft.world.level.BlockCollisions;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.*;

import org.spongepowered.asm.mixin.injection.At;

/** Many particle sweeps encounter only air or full cubes. Only partial blocks read
 * entityShape. Keep one shape per iterator and leave server collisions untouched. */
@Mixin(value = BlockCollisions.class, remap = false)
abstract class AnvCollisionShapeMixin {
    @Shadow @Final private AABB box;
    @Unique private VoxelShape sodiumIntel$partial;

    @WrapOperation(method = "<init>(Lnet/minecraft/world/level/CollisionGetter;Lnet/minecraft/world/phys/shapes/CollisionContext;Lnet/minecraft/world/phys/AABB;ZLjava/util/function/BiFunction;)V", require = 1, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/phys/shapes/Shapes;create(Lnet/minecraft/world/phys/AABB;)Lnet/minecraft/world/phys/shapes/VoxelShape;"))
    private VoxelShape sodiumIntel$defer(AABB bounds, Operation<VoxelShape> create) {
        return IntelHardware.cachedIntelVulkan(Feature.AMBIENT_PLAN) ? null : create.call(bounds);
    }

    @ModifyExpressionValue(method = "computeNext", require = 1, at = @At(value = "FIELD",
            target = "Lnet/minecraft/world/level/BlockCollisions;entityShape:Lnet/minecraft/world/phys/shapes/VoxelShape;"))
    private VoxelShape sodiumIntel$onDemand(VoxelShape eager) {
        if (eager != null) return eager;
        if (sodiumIntel$partial == null) sodiumIntel$partial = Shapes.create(box);
        return sodiumIntel$partial;
    }
}
