package dev.sodiumintel.mixin;

import dev.sodiumintel.IntelHardware;
import it.unimi.dsi.fastutil.objects.Object2ObjectArrayMap;
import java.util.HashMap;
import java.util.Map;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import static dev.sodiumintel.DriverPlan.Feature.IRIS_VIEWS;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.WorldRenderPass", remap = false)
abstract class AnvWorldResourcesMixin {
    @Shadow @Final @Mutable private Map<String, Object> resources;

    // Iris clears the map before each draw. The small, pass-local array drops
    // all old values on clear, grows on demand and avoids per-binding nodes.
    @Inject(method = "<init>", at = @At("RETURN"), require = 0)
    private void sodiumIntel$resources(CallbackInfo ci) {
        if (IntelHardware.cachedIntelVulkan(IRIS_VIEWS) && resources.getClass() == HashMap.class && resources.isEmpty())
            resources = new Object2ObjectArrayMap<>(8);
    }
}
