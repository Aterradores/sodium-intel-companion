package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.sodiumintel.CpuAudit;
import dev.sodiumintel.IntelHardware;
import static dev.sodiumintel.DriverPlan.Feature.IRIS_VIEWS;
import dev.sodiumintel.RenderView;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Map;

/** Keep one live, read-only view per backing map. No resolved textures or handles are cached. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.samplers.ProgramSamplers", remap = false)
abstract class IrisSamplerViewsMixin {
    @Unique private RenderView sodiumIntel$samplers;
    @Unique private RenderView sodiumIntel$images;

    @WrapOperation(method = "getSamplers", at = @At(value = "INVOKE",
            target = "Ljava/util/Collections;unmodifiableMap(Ljava/util/Map;)Ljava/util/Map;"), require = 0)
    private Map<?, ?> sodiumIntel$samplers(Map<?, ?> input, Operation<Map<?, ?>> original) {
        if (!IntelHardware.cachedIntelVulkan(IRIS_VIEWS)) return original.call(input);
        var cached = sodiumIntel$samplers;
        if (cached == null || cached.source() != input) {
            sodiumIntel$samplers = cached = new RenderView(input, original.call(input));
        } else if (CpuAudit.ENABLED) {
            CpuAudit.checkView(cached.view(), original.call(input));
        }
        return cached.view();
    }

    @WrapOperation(method = "getImages", at = @At(value = "INVOKE",
            target = "Ljava/util/Collections;unmodifiableMap(Ljava/util/Map;)Ljava/util/Map;"), require = 0)
    private Map<?, ?> sodiumIntel$images(Map<?, ?> input, Operation<Map<?, ?>> original) {
        if (!IntelHardware.cachedIntelVulkan(IRIS_VIEWS)) return original.call(input);
        var cached = sodiumIntel$images;
        if (cached == null || cached.source() != input) {
            sodiumIntel$images = cached = new RenderView(input, original.call(input));
        } else if (CpuAudit.ENABLED) {
            CpuAudit.checkView(cached.view(), original.call(input));
        }
        return cached.view();
    }
}
