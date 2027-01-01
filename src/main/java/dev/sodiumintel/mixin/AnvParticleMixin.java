package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.sodiumintel.CpuAudit;
import dev.sodiumintel.IntelHardware;
import dev.sodiumintel.ParticleSweep;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import java.util.List;
import static dev.sodiumintel.DriverPlan.Feature.AMBIENT_PLAN;

@Mixin(value = Particle.class, remap = false)
abstract class AnvParticleMixin {
    @WrapOperation(method = "move(DDD)V", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Entity;collideBoundingBox(Lnet/minecraft/world/phys/shapes/CollisionContext;"
                    + "Lnet/minecraft/world/phys/Vec3;Lnet/minecraft/world/phys/AABB;Lnet/minecraft/world/level/Level;"
                    + "Ljava/util/List;)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 sodiumIntel$sweep(CollisionContext context, Vec3 delta, AABB box, Level level,
            List<VoxelShape> extra, Operation<Vec3> original) {
        if (level.getClass() == ClientLevel.class && extra.isEmpty()
                && IntelHardware.cachedIntelVulkan(AMBIENT_PLAN) && ParticleSweep.clear(level, context, box, delta)) {
            if (!CpuAudit.ENABLED) return delta;
            return CpuAudit.checkSweep(delta, original.call(context, delta, box, level, extra));
        }
        return original.call(context, delta, box, level, extra);
    }
}
