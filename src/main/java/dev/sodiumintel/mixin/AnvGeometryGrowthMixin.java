package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import dev.sodiumintel.AnvGeometryGrowth;
import dev.sodiumintel.DriverPlan;
import dev.sodiumintel.IntelHardware;
import dev.sodiumintel.PatrixCtmIndex;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Geometry only in Sodium 0.9.4. No access to buffers, fences or recorded commands. */
@Mixin(targets = "net.caffeinemc.mods.sodium.client.gpu.arena.ArenaAggregator$2", remap = false)
abstract class AnvGeometryGrowthMixin {
    @ModifyReturnValue(method = "calculateArenaSize(IJ)J", at = @At("RETURN"), require = 0)
    private long sodiumIntel$geometryCapacity(long offered, int count, long minimum) {
        if (count != 1 || minimum != 0 || !IntelHardware.cachedIntelVulkan(DriverPlan.Feature.ANV_GEOMETRY)
                || !PatrixCtmIndex.active()) return offered;
        var profile = IntelHardware.current();
        if (profile.deviceId() != 0x5917 || !profile.isIntegratedUma()
                || profile.driverBranch() != IntelHardware.DriverBranch.MESA_ANV) return offered;
        var client = Minecraft.getInstance();
        if (client == null || client.options == null) return offered;
        return AnvGeometryGrowth.initial(offered, minimum, count, client.options.renderDistance().get());
    }
}
