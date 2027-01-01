package dev.sodiumintel.mixin;

import dev.sodiumintel.IntelHardware;
import dev.sodiumintel.MeshTimeBufferPolicy;
import net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(value = UniformBufferManager.class, remap = false)
abstract class MeshTimeBufferMixin {
    @ModifyVariable(method = "resizeIfNeeded", at = @At("STORE"), ordinal = 0, require = 1)
    private long sodiumIntel$includeRequestedRegion(long sodiumCapacity, int regionIndex) {
        if (!IntelHardware.current().intelVulkan()) return sodiumCapacity;
        // Upstream's id * 1024 ends at the start of the requested region when an id
        // jump exceeds doubling. Include its last section before the mapped write.
        return MeshTimeBufferPolicy.correctedCapacity(sodiumCapacity, regionIndex);
    }
}
