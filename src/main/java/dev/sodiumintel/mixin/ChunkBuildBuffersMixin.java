package dev.sodiumintel.mixin;

import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.MeshBufferPolicy;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.ChunkBuildBuffers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

@Mixin(value = ChunkBuildBuffers.class, remap = false)
abstract class ChunkBuildBuffersMixin {
    @ModifyConstant(method = "<init>", constant = @Constant(intValue = 131072), require = 1)
    private int sodiumIntel$boundInitialScratchAllocation(int capacity) {
        // ChunkBuilder creates its worker and local contexts on the render thread, before
        // starting each worker. No device lookup or extra synchronization enters a worker job.
        return MeshBufferPolicy.initialVertexCapacity(capacity, IntelCompanion.terrainMemory());
    }
}
