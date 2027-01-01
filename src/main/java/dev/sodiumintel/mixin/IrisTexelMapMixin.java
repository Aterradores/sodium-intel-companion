package dev.sodiumintel.mixin;

import dev.sodiumintel.CpuAudit;
import dev.sodiumintel.IntelHardware;
import static dev.sodiumintel.DriverPlan.Feature.IRIS_VIEWS;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Each world pass gets its own growable texel map. No sharing or lifetime changes. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.vulkan.VulkanWorldCommands", remap = false)
abstract class IrisTexelMapMixin {
    @Redirect(method = "<init>(Lcom/mojang/renderpearl/backend/api/RenderPassBackend;Z)V",
            at = @At(value = "NEW", target = "it/unimi/dsi/fastutil/objects/Object2LongOpenHashMap"), require = 0)
    private Object2LongOpenHashMap<?> sodiumIntel$compactTexels() {
        if (!IntelHardware.cachedIntelVulkan(IRIS_VIEWS)) return new Object2LongOpenHashMap<>();
        if (CpuAudit.ENABLED) return CpuAudit.texelPass();
        return new Object2LongOpenHashMap<>(1);
    }
}
