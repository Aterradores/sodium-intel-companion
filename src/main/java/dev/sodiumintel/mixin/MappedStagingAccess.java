package dev.sodiumintel.mixin;

import it.unimi.dsi.fastutil.PriorityQueue;
import net.caffeinemc.mods.sodium.client.gpu.arena.staging.MappedStagingBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = MappedStagingBuffer.class, remap = false)
public interface MappedStagingAccess {
    @Accessor("capacity")
    int sodiumIntel$capacity();

    @Accessor("remaining")
    int sodiumIntel$remaining();

    @Accessor("pendingCopies")
    PriorityQueue<?> sodiumIntel$pendingCopies();
}
