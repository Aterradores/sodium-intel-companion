package dev.sodiumintel;

import dev.sodiumintel.mixin.AmbientSamplerAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.world.attribute.*;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Specialize the single immutable biome layer of the 26.3 ambient particle query. */
public final class AmbientParticlePlan {
    private final List<AmbientParticle> base;
    private final EnvironmentAttributeLayer.Positional<List<AmbientParticle>> layer;

    private AmbientParticlePlan(List<AmbientParticle> base,
                                EnvironmentAttributeLayer.Positional<List<AmbientParticle>> layer) {
        this.base = base;
        this.layer = layer;
    }

    @SuppressWarnings("unchecked")
    public static AmbientParticlePlan create(Object sampler) {
        if (!(sampler instanceof AmbientSamplerAccess view) || !view.sodiumIntel$positional()) return null;
        var layers = view.sodiumIntel$layers();
        if (layers.size() != 1 || !(layers.getFirst() instanceof EnvironmentAttributeLayer.Positional<?> position)
                || !(view.sodiumIntel$base() instanceof List<?> base)) return null;
        // Do not specialize custom positional layers. In this version the vanilla
        // biome layer is a non-escaping lambda defined by EnvironmentAttributeSystem.
        Class<?> type = position.getClass();
        if (!type.isHidden() || type.getNestHost() != EnvironmentAttributeSystem.class) return null;
        return new AmbientParticlePlan((List<AmbientParticle>) base,
                (EnvironmentAttributeLayer.Positional<List<AmbientParticle>>) position);
    }

    public List<AmbientParticle> sample(BlockPos pos) {
        // Never cache the result or the mutable BlockPos. Delegate the position
        // lookup and every modifier to Minecraft, preserving the block centre.
        return EnvironmentAttributes.AMBIENT_PARTICLES.sanitizeValue(
                layer.applyPositional(base, Vec3.atCenterOf(pos), null));
    }
}
