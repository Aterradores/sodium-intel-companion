package dev.sodiumintel.mixin;

import net.caffeinemc.mods.sodium.client.gpu.arena.staging.MappedStagingBuffer;
import net.caffeinemc.mods.sodium.client.gpu.arena.staging.MojangStagingBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = MojangStagingBuffer.class, remap = false)
public interface MojangStagingAccess {
    @Accessor("staging")
    MappedStagingBuffer sodiumIntel$mapped();
}
