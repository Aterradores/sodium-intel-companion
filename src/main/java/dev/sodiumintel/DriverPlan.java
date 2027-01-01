package dev.sodiumintel;

import dev.sodiumintel.IntelSettings.Mode;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

import static dev.sodiumintel.DriverPlan.Feature.*;

/** Immutable launch permissions. No references to graphics APIs or mod containers. */
public record DriverPlan(Mode mode, Set<Feature> enabled) {
    public enum Feature {
        WDDM_DESTRUCTION, MAPPED_STAGING, TERRAIN_BARRIERS, BINDING_PLAN, EXTENDED_SHADER,
        DRAW_UNIFORMS, IRIS_VIEWS, FACE_CULLING_CACHE, CHUNK_INDEX, AMBIENT_PLAN, COMPACT_FOREST,
        MAKEUP_LIGHT_WIND, WIND_PAUSE, SHADOW_PASS, CUTOUT_PREPASS, COMPOSITE_ELISION, AO,
        FRAME_CAPTURE, MESH_MEMORY, ANV_TERRAIN, ANV_INPUT_PACING, ANV_SODIUM_TERRAIN, ANV_SUN_RAYS, ANV_BLOOM, ANV_DBAO, ANV_ASYNC_CULLING,
        ANV_GPU_ECO, ANV_PATRIX_CTM, ANV_CLOUDS, ANV_GEOMETRY;

        public String key() { return "override." + name(); }
    }

    private static final Set<Feature> WINDOWS = Set.copyOf(EnumSet.range(WDDM_DESTRUCTION, MESH_MEMORY));
    // Shared with Windows, but enabled by default on Linux only for a verified Mesa device.
    private static final Set<Feature> MESA_SHARED = Set.of(COMPOSITE_ELISION, AMBIENT_PLAN, IRIS_VIEWS, EXTENDED_SHADER, DRAW_UNIFORMS, BINDING_PLAN, COMPACT_FOREST);
    private static final Set<Feature> MESA_ONLY = Set.of(ANV_TERRAIN, ANV_INPUT_PACING, ANV_SODIUM_TERRAIN, ANV_SUN_RAYS, ANV_BLOOM, ANV_DBAO, ANV_ASYNC_CULLING,
            ANV_GPU_ECO, ANV_PATRIX_CTM, ANV_CLOUDS, ANV_GEOMETRY);

    public DriverPlan {
        if (mode == Mode.AUTO) throw new IllegalArgumentException("Unresolved profile");
        var flags = EnumSet.noneOf(Feature.class);
        flags.addAll(enabled);
        enabled = Collections.unmodifiableSet(flags);
    }

    static DriverPlan startup(IntelSettings.Values settings, String os) {
        Mode early = os.regionMatches(true, 0, "Windows", 0, 7) ? Mode.WINDOWS_WDDM : Mode.LINUX_ANV;
        return resolve(settings, early);
    }

    static DriverPlan resolve(IntelSettings.Values settings, Mode detected) {
        Mode mode = settings.mode() == Mode.AUTO ? detected : settings.mode();
        var flags = EnumSet.copyOf(mode == Mode.WINDOWS_WDDM ? WINDOWS : MESA_ONLY);
        flags.remove(ANV_GPU_ECO); // Never impose an FPS target without explicit consent.
        if (mode == Mode.LINUX_ANV) flags.addAll(MESA_SHARED);
        settings.overrides().forEach((feature, on) -> {
            if (on) flags.add(feature);
            else flags.remove(feature);
        });
        // This queue depends on the WDDM memory model even during A/B trials.
        if (mode == Mode.LINUX_ANV) flags.remove(WDDM_DESTRUCTION);
        else flags.removeAll(MESA_ONLY);
        // The alternate variants share the transformed base vertex/fragment programs.
        if (flags.contains(WIND_PAUSE) || flags.contains(SHADOW_PASS) || flags.contains(CUTOUT_PREPASS)) {
            if (Boolean.FALSE.equals(settings.overrides().get(MAKEUP_LIGHT_WIND))) {
                flags.removeAll(Set.of(WIND_PAUSE, SHADOW_PASS, CUTOUT_PREPASS));
            } else flags.add(MAKEUP_LIGHT_WIND);
        }
        if (Boolean.getBoolean("sodiumintel.capture") || Boolean.getBoolean("sodiumintel.gpu")
                || Boolean.getBoolean("sodiumintel.irisProfiler")) flags.add(FRAME_CAPTURE);
        return new DriverPlan(mode, flags);
    }

    // A late driver probe can revoke permissions, never install missing hooks.
    DriverPlan limitedTo(DriverPlan installed) {
        var flags = EnumSet.noneOf(Feature.class);
        flags.addAll(enabled);
        flags.retainAll(installed.enabled);
        return new DriverPlan(mode, flags);
    }

    DriverPlan forDevice(boolean intelVulkan, boolean wddm, boolean mesa) {
        var flags = EnumSet.noneOf(Feature.class);
        flags.addAll(enabled);
        if (!intelVulkan) flags.retainAll(Set.of(FRAME_CAPTURE));
        if (!wddm) flags.remove(WDDM_DESTRUCTION);
        if (!mesa) {
            flags.removeAll(MESA_ONLY);
            if (mode == Mode.LINUX_ANV) flags.removeAll(MESA_SHARED);
        }
        // Never apply WDDM shader specializations to an unrecognized ICD.
        if (!wddm && !mesa) flags.removeAll(Set.of(MAKEUP_LIGHT_WIND, WIND_PAUSE, CUTOUT_PREPASS, SHADOW_PASS));
        return new DriverPlan(mode, flags);
    }

    public boolean has(Feature feature) { return enabled.contains(feature); }

    public Set<Feature> disabled() {
        var off = EnumSet.allOf(Feature.class);
        off.removeAll(enabled);
        return Collections.unmodifiableSet(off);
    }

    public boolean allowsMixin(String name) {
        return switch (name) {
            case "AnvSodiumShaderMixin", "AnvSodiumVariantMixin" -> has(ANV_SODIUM_TERRAIN);
            case "AnvInputMixin" -> has(ANV_INPUT_PACING) || has(ANV_GPU_ECO);
            case "AnvGeometryGrowthMixin" -> has(ANV_GEOMETRY);
            case "AnvSubmitMixin" -> has(ANV_INPUT_PACING);
            case "ContinuityPackMixin", "ContinuityPredicatesMixin", "ContinuityPredicatesFactoryMixin",
                 "ContinuityQuadProcessorsMixin", "ContinuitySpriteMixin", "ContinuityResetMixin" -> has(ANV_PATRIX_CTM);
            case "DestructionQueueMixin", "ArenaAggregatorMixin", "ArenaGeometryGrowthMixin" -> has(WDDM_DESTRUCTION);
            case "VulkanCommandEncoderAccess" -> has(WDDM_DESTRUCTION) || has(TERRAIN_BARRIERS);
            case "MappedStagingBufferMixin" -> has(MAPPED_STAGING) || has(TERRAIN_BARRIERS);
            case "MappedStagingAccess", "MojangStagingAccess", "RegionStagingLifecycleMixin" -> has(MAPPED_STAGING);
            case "SodiumRendererReloadMixin" -> has(MAPPED_STAGING) || has(WDDM_DESTRUCTION);
            case "BufferArenaCopyBatchMixin", "VulkanCommandEncoderMixin" -> has(TERRAIN_BARRIERS);
            case "IrisVulkanPackResourcesAccess", "IrisVulkanSamplerHeapAccess",
                 "IrisVulkanSamplerHeapFrameMixin", "IrisVulkanShaderBindingsMixin" -> has(BINDING_PLAN);
            case "IrisExtendedShaderMixin", "IrisExtendedShaderVariantMixin" -> has(EXTENDED_SHADER);
            case "IrisDrawUniformMixin", "IrisUniformLayoutMixin" -> has(DRAW_UNIFORMS);
            case "AnvRenderPassKeysMixin", "AnvWorldResourcesMixin", "AnvTextureLookupMixin" ->
                    mode == Mode.LINUX_ANV && has(IRIS_VIEWS);
            case "IrisColorViewsMixin", "IrisQualifierMixin", "IrisTexelMapMixin",
                 "IrisSamplerViewsMixin", "IrisPhaseNameMixin" -> has(IRIS_VIEWS);
            case "ChunkRenderListFaceCacheMixin", "TerrainFaceCacheMixin" -> has(FACE_CULLING_CACHE);
            case "ClientChunkIndexMixin" -> has(CHUNK_INDEX);
            case "AnvParticleMixin", "AnvCollisionShapeMixin" -> mode == Mode.LINUX_ANV && has(AMBIENT_PLAN);
            case "AmbientSamplerAccess", "AmbientSystemAccess", "ClientAmbientParticlesMixin" -> has(AMBIENT_PLAN);
            case "CompactFallbackMixin" -> has(COMPACT_FOREST) || has(ANV_ASYNC_CULLING);
            case "AnvPortalMixin" -> has(ANV_ASYNC_CULLING);
            case "IrisCompositePassElisionMixin" -> has(COMPOSITE_ELISION);
            case "MakeUpShaderCompilerMixin" -> has(MAKEUP_LIGHT_WIND) || has(AO) || has(ANV_TERRAIN) || has(ANV_SUN_RAYS) || has(ANV_BLOOM) || has(ANV_DBAO) || has(ANV_CLOUDS)
                    || Boolean.getBoolean("sodiumintel.diagnostics.dumpMakeUpShaders")
                    || Boolean.getBoolean("sodiumintel.diagnostics.dumpAllShaders");
            // Wind/prepass need shadow scope boundaries and pack reset, even without shadow variants.
            case "IrisShadowPolicyMixin", "IrisShadowTrackerMixin", "IrisVulkanGraphicsShaderMixin",
                 "IrisVulkanGraphicsPipelineMixin" -> has(SHADOW_PASS) || has(WIND_PAUSE) || has(CUTOUT_PREPASS);
            case "SodiumShadowDrawTrackMixin" -> has(SHADOW_PASS);
            case "SodiumCutoutPrepassMixin" -> has(CUTOUT_PREPASS);
            case "SodiumRenderRegionWindMixin", "SodiumWindPauseRendererMixin" -> has(WIND_PAUSE);
            case "FrameMetricsMixin", "TerrainUploadCaptureMixin" -> has(FRAME_CAPTURE);
            // Hardware probe, worker count, initial mesh size, capacity fix and opt-in diagnostics.
            default -> true;
        };
    }
}
