package dev.sodiumintel.mixin;

import dev.sodiumintel.MakeUpShaderPolicy;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** Isolate optional diagnostics and the version-specific Iris shader hook. */
public final class IntelMixinPlugin implements IMixinConfigPlugin {
    private static final String MAKEUP_MIXIN = "dev.sodiumintel.mixin.MakeUpShaderCompilerMixin";
    private static final String VULKAN_DIAGNOSTICS_MIXIN = "dev.sodiumintel.mixin.VulkanRenderPassMixin";
    private static final Set<String> IRIS_DIAGNOSTICS_MIXINS = Set.of(
            "dev.sodiumintel.mixin.IrisGraphicsPipelineTimingMixin",
            "dev.sodiumintel.mixin.IrisComputePipelineTimingMixin",
            "dev.sodiumintel.mixin.IrisMipmapPipelineTimingMixin");


    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        if (mixinClassName.equals("dev.sodiumintel.mixin.AmbientSamplerAccess")
                || mixinClassName.equals("dev.sodiumintel.mixin.AmbientSystemAccess")
                || mixinClassName.equals("dev.sodiumintel.mixin.ClientAmbientParticlesMixin")) {
            return !Boolean.getBoolean("sodiumintel.disableAmbientPlan");
        }
        if (mixinClassName.equals("dev.sodiumintel.mixin.ClientChunkIndexMixin")) {
            return !Boolean.getBoolean("sodiumintel.disableChunkIndex");
        }
        if (mixinClassName.equals("dev.sodiumintel.mixin.CompactFallbackMixin")) {
            return !Boolean.getBoolean("sodiumintel.disableCompactForest")
                    && FabricLoader.getInstance().getModContainer("sodium")
                       .map(mod -> "0.9.4+mc26.3".equals(mod.getMetadata().getVersion().getFriendlyString()))
                       .orElse(false);
        }
        if (VULKAN_DIAGNOSTICS_MIXIN.equals(mixinClassName)) {
            return Boolean.getBoolean("sodiumintel.diagnostics");
        }
        if (mixinClassName.equals("dev.sodiumintel.mixin.IrisColorViewsMixin")) {
            if (Boolean.getBoolean("sodiumintel.disableColorViews")) return false;
        } else if (mixinClassName.equals("dev.sodiumintel.mixin.IrisQualifierMixin")) {
            if (Boolean.getBoolean("sodiumintel.disableQualifierScan")
                    || !FabricLoader.getInstance().getModContainer("io_github_douira_glsl-transformer")
                       .map(mod -> "3.0.0-pre3".equals(mod.getMetadata().getVersion().getFriendlyString()))
                       .orElse(false)) return false;
        } else if (mixinClassName.equals("dev.sodiumintel.mixin.IrisSamplerViewsMixin")) {
            if (Boolean.getBoolean("sodiumintel.disableSamplerViews")) return false;
        } else if (mixinClassName.equals("dev.sodiumintel.mixin.IrisPhaseNameMixin")) {
            if (Boolean.getBoolean("sodiumintel.disablePhaseNames")) return false;
        } else if (mixinClassName.equals("dev.sodiumintel.mixin.IrisTexelMapMixin")) {
            if (Boolean.getBoolean("sodiumintel.disableCompactTexels")) return false;
        } else if (mixinClassName.equals("dev.sodiumintel.mixin.IrisUniformLayoutMixin")
                || mixinClassName.equals("dev.sodiumintel.mixin.IrisDrawUniformMixin")) {
            if (Boolean.getBoolean("sodiumintel.disableDrawUniformPlan")) return false;
        } else if (IRIS_DIAGNOSTICS_MIXINS.contains(mixinClassName)) {
            if (!Boolean.getBoolean("sodiumintel.diagnostics")) return false;
        } else if (!MAKEUP_MIXIN.equals(mixinClassName)) {
            return true;
        }
        return FabricLoader.getInstance().getModContainer("iris")
                .map(mod -> MakeUpShaderPolicy.SUPPORTED_IRIS_VERSION.equals(mod.getMetadata().getVersion().getFriendlyString()))
                .orElse(false);
    }

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
