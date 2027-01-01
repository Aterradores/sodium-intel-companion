package dev.sodiumintel.mixin;

import net.minecraft.world.attribute.EnvironmentAttributeLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

@Mixin(targets = "net.minecraft.world.attribute.EnvironmentAttributeSystem$ValueSampler")
public interface AmbientSamplerAccess {
    @Accessor("isAffectedByPosition") boolean sodiumIntel$positional();
    @Accessor("baseValue") Object sodiumIntel$base();
    @Accessor("layers") List<EnvironmentAttributeLayer<?>> sodiumIntel$layers();
}
