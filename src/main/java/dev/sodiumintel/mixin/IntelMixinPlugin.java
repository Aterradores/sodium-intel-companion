package dev.sodiumintel.mixin;

import dev.sodiumintel.MakeUpShaderPolicy;
import dev.sodiumintel.IntelSettings;
import dev.sodiumintel.DriverPlan;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

/** Isolate optional diagnostics and the version-specific Iris shader hook. */
public final class IntelMixinPlugin implements IMixinConfigPlugin {
    private final DriverPlan plan;
    private final Consumer<String> omitted;
    private final Function<String, String> version;

    public IntelMixinPlugin() {
        this(IntelSettings.startup(), IntelSettings::omitted, id -> FabricLoader.getInstance()
                .getModContainer(id).map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse(null));
    }

    public IntelMixinPlugin(DriverPlan plan, Consumer<String> omitted, Function<String, String> version) {
        this.version = version;
        this.plan = plan;
        this.omitted = omitted;
    }

    private static final String MAKEUP_MIXIN = "dev.sodiumintel.mixin.MakeUpShaderCompilerMixin";
    private static final Set<String> VULKAN_DIAGNOSTICS_MIXINS = Set.of(
            "dev.sodiumintel.mixin.VulkanRenderPassMixin",
            "dev.sodiumintel.mixin.VulkanDevicePipelineCacheMixin",
            "dev.sodiumintel.mixin.VulkanRenderPipelineMixin");
    private static final Set<String> IRIS_DIAGNOSTICS_MIXINS = Set.of(
            "dev.sodiumintel.mixin.IrisGraphicsPipelineTimingMixin",
            "dev.sodiumintel.mixin.IrisComputePipelineTimingMixin",
            "dev.sodiumintel.mixin.IrisMipmapPipelineTimingMixin");


    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        String name = mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1);
        if (!plan.allowsMixin(name)) {
            omitted.accept(name);
            return false;
        }
        if (name.equals("AnvGeometryGrowthMixin")) {
            return "0.9.4+mc26.3".equals(version.apply("sodium"))
                    && !Boolean.getBoolean("sodiumintel.disable_anv_geometry");
        }
        if (name.startsWith("Continuity")) {
            if (name.equals("ContinuitySpriteMixin") && (Boolean.getBoolean("sodiumintel.disable_ctm_sprites")
                    || !"17.0.23+79385d0b5d".equals(version.apply("fabric-renderer-api-v1")))) return false;
            if (name.equals("ContinuityResetMixin") && Boolean.getBoolean("sodiumintel.disable_ctm_reset")) return false;
            return "3.0.1+26.3".equals(version.apply("continuity"))
                    && version.apply("entity_texture_features") != null
                    && version.apply("entity_model_features") != null;
        }
        if (name.equals("AnvSodiumShaderMixin") || name.equals("AnvSodiumVariantMixin")) {
            return "0.9.4+mc26.3".equals(version.apply("sodium"))
                    && !Boolean.getBoolean("sodiumintel.disableCompatibleShaderOptimizations")
                    && Boolean.parseBoolean(System.getProperty("sodiumintel.compatibleShaderOptimizations", "true"));
        }
        if (mixinClassName.startsWith("dev.sodiumintel.mixin.Gpu")) {
            if (!Boolean.getBoolean("sodiumintel.gpu")) return false;
            if (mixinClassName.endsWith("GpuEncoderMixin") || mixinClassName.endsWith("GpuSubmissionMixin")
                    || mixinClassName.endsWith("GpuQueueMixin")) return true;
            if (!Boolean.getBoolean("sodiumintel.gpu.detail")) return false;
            if (mixinClassName.endsWith("GpuLayerMixin")) return "0.9.4+mc26.3".equals(version.apply("sodium"));
            return MakeUpShaderPolicy.SUPPORTED_IRIS_VERSION.equals(version.apply("iris"));
        }
        if (mixinClassName.equals("dev.sodiumintel.mixin.ArenaGeometryGrowthMixin")) {
            return (Boolean.getBoolean("sodiumintel.experimental.boundGeometry") || Boolean.getBoolean("sodiumintel.gpu"))
                    && "0.9.4+mc26.3".equals(version.apply("sodium"));
        }
        if (mixinClassName.equals("dev.sodiumintel.mixin.AnvParticleMixin")
                || mixinClassName.equals("dev.sodiumintel.mixin.AnvCollisionShapeMixin")
                || mixinClassName.equals("dev.sodiumintel.mixin.AmbientSamplerAccess")
                || mixinClassName.equals("dev.sodiumintel.mixin.AmbientSystemAccess")
                || mixinClassName.equals("dev.sodiumintel.mixin.ClientAmbientParticlesMixin")) {
            return !Boolean.getBoolean("sodiumintel.disableAmbientPlan");
        }
        if (mixinClassName.equals("dev.sodiumintel.mixin.ClientChunkIndexMixin")) {
            return !Boolean.getBoolean("sodiumintel.disableChunkIndex");
        }
        if (name.equals("CompactFallbackMixin") || name.equals("AnvPortalMixin")) {
            return !Boolean.getBoolean("sodiumintel.disableCompactForest")
                    && "0.9.4+mc26.3".equals(version.apply("sodium"));
        }
        if (mixinClassName.equals("dev.sodiumintel.mixin.SodiumCutoutPrepassMixin")) {
            return !Boolean.getBoolean("sodiumintel.disableCutoutPrepass")
                    && "0.9.4+mc26.3".equals(version.apply("sodium"))
                    && MakeUpShaderPolicy.SUPPORTED_IRIS_VERSION.equals(version.apply("iris"));
        }
        if (mixinClassName.equals("dev.sodiumintel.mixin.SodiumShadowDrawTrackMixin")) {
            return !Boolean.getBoolean("sodiumintel.disableFastShadowVariant")
                    && "0.9.4+mc26.3".equals(version.apply("sodium"))
                    && MakeUpShaderPolicy.SUPPORTED_IRIS_VERSION.equals(version.apply("iris"));
        }
        if (mixinClassName.equals("dev.sodiumintel.mixin.IrisVulkanPackResourcesAccess")
                || mixinClassName.equals("dev.sodiumintel.mixin.IrisVulkanSamplerHeapAccess")
                || mixinClassName.equals("dev.sodiumintel.mixin.IrisVulkanSamplerHeapFrameMixin")
                || mixinClassName.equals("dev.sodiumintel.mixin.IrisVulkanShaderBindingsMixin")) {
            return !Boolean.getBoolean("sodiumintel.disableVulkanBindingPlan")
                    && MakeUpShaderPolicy.SUPPORTED_IRIS_VERSION.equals(version.apply("iris"));
        }
        if (mixinClassName.equals("dev.sodiumintel.mixin.IrisExtendedShaderVariantMixin")
                || mixinClassName.equals("dev.sodiumintel.mixin.IrisExtendedShaderMixin")) {
            return !Boolean.getBoolean("sodiumintel.disableExtendedShaderPlan")
                    && MakeUpShaderPolicy.SUPPORTED_IRIS_VERSION.equals(version.apply("iris"));
        }
        if (mixinClassName.equals("dev.sodiumintel.mixin.IrisShadowPolicyMixin")
                || mixinClassName.equals("dev.sodiumintel.mixin.IrisShadowTrackerMixin")
                || mixinClassName.equals("dev.sodiumintel.mixin.IrisVulkanGraphicsShaderMixin")
                || mixinClassName.equals("dev.sodiumintel.mixin.IrisVulkanGraphicsPipelineMixin")) {
            return MakeUpShaderPolicy.SUPPORTED_IRIS_VERSION.equals(version.apply("iris"));
        }
        if (mixinClassName.equals("dev.sodiumintel.mixin.BufferArenaCopyBatchMixin")) {
            return !Boolean.getBoolean("sodiumintel.disableArenaCopyBatching")
                    && !Boolean.getBoolean("sodiumintel.disableCopyBarrierBatching");
        }
        if (VULKAN_DIAGNOSTICS_MIXINS.contains(mixinClassName)) {
            return Boolean.getBoolean("sodiumintel.diagnostics");
        }
        if (mixinClassName.equals("dev.sodiumintel.mixin.IrisBindProfileMixin")
                || mixinClassName.equals("dev.sodiumintel.mixin.IrisClearProfileMixin")) {
            if (!Boolean.getBoolean("sodiumintel.irisProfiler")) return false;
        } else if (mixinClassName.equals("dev.sodiumintel.mixin.IrisCompositePassElisionMixin")) {
            if (Boolean.getBoolean("sodiumintel.disableCompositePassElision")) return false;
        } else if (mixinClassName.equals("dev.sodiumintel.mixin.AnvRenderPassKeysMixin")
                || mixinClassName.equals("dev.sodiumintel.mixin.AnvWorldResourcesMixin")
                || mixinClassName.equals("dev.sodiumintel.mixin.AnvTextureLookupMixin")) {
            if (Boolean.getBoolean("sodiumintel.disableAnvDrawReuse")) return false;
        } else if (mixinClassName.equals("dev.sodiumintel.mixin.IrisColorViewsMixin")) {
            if (Boolean.getBoolean("sodiumintel.disableColorViews")) return false;
        } else if (mixinClassName.equals("dev.sodiumintel.mixin.IrisQualifierMixin")) {
            if (Boolean.getBoolean("sodiumintel.disableQualifierScan")
                    || !"3.0.0-pre3".equals(version.apply("io_github_douira_glsl-transformer"))) return false;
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
        return MakeUpShaderPolicy.SUPPORTED_IRIS_VERSION.equals(version.apply("iris"));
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
        if ("dev.sodiumintel.mixin.SodiumShadowDrawTrackMixin".equals(mixinClassName)) {
            dev.sodiumintel.ShadowPassPolicy.markSodiumDrawTrackerApplied();
        } else if ("dev.sodiumintel.mixin.IrisShadowTrackerMixin".equals(mixinClassName)) {
            dev.sodiumintel.ShadowPassPolicy.markIrisShadowTrackerApplied();
        } else if ("dev.sodiumintel.mixin.IrisShadowPolicyMixin".equals(mixinClassName)) {
            dev.sodiumintel.ShadowPassPolicy.markIrisShadowPolicyApplied();
        }
    }
}
