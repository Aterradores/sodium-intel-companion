package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.renderpearl.util.TextureViewAndSampler;
import dev.sodiumintel.CpuAudit;
import dev.sodiumintel.IntelHardware;
import java.util.Map;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import static dev.sodiumintel.DriverPlan.Feature.IRIS_VIEWS;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.programs.ExtendedShader", remap = false)
abstract class AnvTextureLookupMixin {
    @Shadow private Map<String, Object> drawResources;
    // Preserve alias priority and skip bindings of the wrong type as Iris does.
    @Unique private static final String[][] sodiumIntel$aliases = {
            {"Sampler0", "u_BlockTex", "u_MainSampler"}, {"Sampler1"}, {"Sampler2", "u_LightTex", "u_Lightmap"}
    };

    @WrapMethod(method = "texture(I)Lcom/mojang/renderpearl/util/TextureViewAndSampler;", remap = false, require = 0)
    private TextureViewAndSampler sodiumIntel$lookup(int unit, Operation<TextureViewAndSampler> original) {
        if (unit < 0 || unit >= sodiumIntel$aliases.length || !IntelHardware.cachedIntelVulkan(IRIS_VIEWS))
            return original.call(unit);
        TextureViewAndSampler selected = null;
        for (String alias : sodiumIntel$aliases[unit]) {
            if (drawResources.get(alias) instanceof TextureViewAndSampler binding) {
                selected = binding;
                break;
            }
        }
        if (unit == 0 && selected == null) return original.call(unit);
        if (CpuAudit.ENABLED) {
            TextureViewAndSampler expected = original.call(unit);
            CpuAudit.checkTexture(selected == expected);
            return expected;
        }
        return selected;
    }
}
