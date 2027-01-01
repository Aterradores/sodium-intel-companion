package dev.sodiumintel;

import dev.sodiumintel.mixin.AmbientSamplerAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.world.attribute.*;
import net.minecraft.world.level.biome.BiomeManager;
import java.lang.reflect.Modifier;
import java.util.Collections;

import java.util.List;

/** Specialize the single immutable biome layer of the 26.3 ambient particle query. */
public final class AmbientParticlePlan {
    private final List<AmbientParticle> base;
    private final BiomeManager biomes;

    private AmbientParticlePlan(List<AmbientParticle> base, BiomeManager biomes) {
        this.base = base;
        this.biomes = biomes;
    }

    // Verify the two vanilla captures once per sampler. Never assume field names,
    // capture order or that a replacement layer uses the current level's manager.
    private static BiomeManager capturedManager(Object layer) {
        BiomeManager manager = null;
        boolean ambient = false;
        try {
            for (var field : layer.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers())) continue;
                if (!Modifier.isFinal(field.getModifiers()) || !field.trySetAccessible()) return null;
                if (field.getType() == BiomeManager.class && manager == null) {
                    manager = (BiomeManager) field.get(layer);
                } else if (field.getType() == EnvironmentAttribute.class && !ambient) {
                    ambient = field.get(layer) == EnvironmentAttributes.AMBIENT_PARTICLES;
                    if (!ambient) return null;
                } else return null;
            }
        } catch (IllegalAccessException | SecurityException unavailable) {
            return null;
        }
        return ambient ? manager : null;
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
        var manager = capturedManager(position);
        if (manager == null) return null;
        IntelCompanion.LOGGER.info("Ambient biome coordinates active");
        return new AmbientParticlePlan((List<AmbientParticle>) base, manager);
    }

    public List<AmbientParticle> sample(BlockPos pos) {
        // Mirror 26.3's non-interpolated biome layer. floor(n + .5) == n,
        // including negative coordinates. Do not retain the mutable position.
        var attribute = EnvironmentAttributes.AMBIENT_PARTICLES;
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        var biome = attribute.isFullResolutionBiomes()
                ? biomes.getBiome(x, y, z)
                : biomes.getNoiseBiomeAtPosition(x + 0.5, y + 0.5, z + 0.5);
        var result = attribute.sanitizeValue(biome.value().getAttributes().applyModifier(attribute, base));
        // doAnimateTick only iterates this result. Reuse the JDK empty iterator.
        return result.isEmpty() ? Collections.emptyList() : result;
    }
}
