package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.sodiumintel.AmbientParticlePlan;
import dev.sodiumintel.CpuAudit;
import dev.sodiumintel.IntelHardware;
import static dev.sodiumintel.DriverPlan.Feature.AMBIENT_PLAN;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.attribute.EnvironmentAttributes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
abstract class ClientAmbientParticlesMixin {
    @Shadow public abstract EnvironmentAttributeSystem environmentAttributes();

    @Unique private Object sodiumIntel$ambientSampler;
    @Unique private EnvironmentAttributeSystem sodiumIntel$ambientSystem;
    @Unique private AmbientParticlePlan sodiumIntel$ambientPlan;

    @Inject(method = "animateTick(III)V", at = @At("HEAD"), require = 0)
    private void sodiumIntel$prepareAmbient(int x, int y, int z, CallbackInfo ci) {
        var system = environmentAttributes();
        if (!IntelHardware.cachedIntelVulkan(AMBIENT_PLAN) || system == null || system.getClass() != EnvironmentAttributeSystem.class
                || !(system instanceof AmbientSystemAccess access)) {
            sodiumIntel$ambientSystem = null;
            sodiumIntel$ambientSampler = null;
            sodiumIntel$ambientPlan = null;
            return;
        }
        Object sampler = access.sodiumIntel$samplers().get(EnvironmentAttributes.AMBIENT_PARTICLES);
        if (sampler != sodiumIntel$ambientSampler || system != sodiumIntel$ambientSystem) {
            sodiumIntel$ambientSystem = system;
            sodiumIntel$ambientSampler = sampler;
            sodiumIntel$ambientPlan = AmbientParticlePlan.create(sampler);
        }
    }

    @WrapOperation(method = "doAnimateTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/attribute/EnvironmentAttributeSystem;getValue(Lnet/minecraft/world/attribute/EnvironmentAttribute;Lnet/minecraft/core/BlockPos;)Ljava/lang/Object;"),
            require = 0)
    private Object sodiumIntel$sampleAmbient(EnvironmentAttributeSystem system, EnvironmentAttribute<?> attribute,
                                            BlockPos pos, Operation<Object> original) {
        var plan = sodiumIntel$ambientPlan;
        if (plan == null || system != sodiumIntel$ambientSystem || attribute != EnvironmentAttributes.AMBIENT_PARTICLES) {
            return original.call(system, attribute, pos);
        }
        Object result = plan.sample(pos);
        if (CpuAudit.ENABLED) return CpuAudit.checkAmbient(result, original.call(system, attribute, pos));
        return result;
    }
}
