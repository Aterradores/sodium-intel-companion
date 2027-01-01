package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.sodiumintel.CpuAudit;
import dev.sodiumintel.IntelHardware;
import dev.sodiumintel.RenderPassKeys;
import it.unimi.dsi.fastutil.objects.Object2LongMap;
import java.util.function.ToLongFunction;
import net.irisshaders.iris.vulkan.VulkanRenderPassCache.Key;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import static dev.sodiumintel.DriverPlan.Feature.IRIS_VIEWS;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.vulkan.VulkanRenderPassCache", remap = false)
abstract class AnvRenderPassKeysMixin {
    @Shadow @Final private Object2LongMap<?> renderPasses;
    @Shadow private volatile boolean closed;
    @Unique private RenderPassKeys sodiumIntel$keys;

    @Unique
    boolean sodiumIntel$reuseEnabled() {
        return IntelHardware.cachedIntelVulkan(IRIS_VIEWS);
    }

    // Check Iris 1.12.3's actual immutable attachments without building a second key.
    @Unique
    private static boolean sodiumIntel$matches(Object cached, int[] formats, int depth, int[] loads,
                                               int depthLoad, int colorLayout) {
        if (!(cached instanceof Key key) || key.colors().size() != formats.length) return false;
        for (int i = 0; i < formats.length; i++) {
            var color = key.colors().get(i);
            if (color.format() != formats[i] || color.load() != loads[i] || color.layout() != colorLayout)
                return false;
        }
        var z = key.depth();
        return depth == 0 ? z == null : z != null && z.format() == depth && z.load() == depthLoad && z.layout() == 1;
    }

    @Inject(method = "get([II[III)J", at = @At("HEAD"), cancellable = true, require = 0)
    void sodiumIntel$lookup(int[] formats, int depth, int[] loads, int depthLoad,
                                    int colorLayout, CallbackInfoReturnable<Long> result) {
        if (closed || !sodiumIntel$reuseEnabled()
                || sodiumIntel$keys == null || !RenderPassKeys.eligible(formats, loads)) return;
        Object key = sodiumIntel$keys.find(formats, depth, loads, depthLoad, colorLayout);
        if (key == null) return;
        // VulkanRenderPassCache remains the only authority for a native handle.
        long pass = renderPasses.getLong(key);
        if (pass == 0 || pass == renderPasses.defaultReturnValue()) return;
        if (CpuAudit.ENABLED) {
            boolean same = sodiumIntel$matches(key, formats, depth, loads, depthLoad, colorLayout);
            CpuAudit.checkPassKey(same);
            if (!same) return;
        }
        result.setReturnValue(pass);
    }

    @WrapOperation(method = "get([II[III)J", require = 0, at = @At(value = "INVOKE",
            target = "Lit/unimi/dsi/fastutil/objects/Object2LongMap;computeLongIfAbsent(Ljava/lang/Object;Ljava/util/function/ToLongFunction;)J"))
    long sodiumIntel$remember(Object2LongMap<?> map, Object key, ToLongFunction<?> factory,
            Operation<Long> original, int[] formats, int depth, int[] loads, int depthLoad, int colorLayout) {
        Long pass = original.call(map, key, factory);
        // A null wrapper cannot be unboxed. Treat it as the owner's missing value.
        if (pass == null) return map.defaultReturnValue();
        if (pass == 0L || pass == map.defaultReturnValue() || key == null || closed || map != renderPasses
                || !sodiumIntel$reuseEnabled() || !RenderPassKeys.eligible(formats, loads)) return pass;
        if (sodiumIntel$keys == null) sodiumIntel$keys = new RenderPassKeys();
        sodiumIntel$keys.remember(formats, depth, loads, depthLoad, colorLayout, key);
        return pass;
    }
}
