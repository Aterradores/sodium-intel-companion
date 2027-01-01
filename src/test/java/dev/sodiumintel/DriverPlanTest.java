package dev.sodiumintel;

import com.google.gson.JsonParser;
import com.mojang.renderpearl.api.device.DeviceType;
import dev.sodiumintel.IntelSettings.Mode;
import dev.sodiumintel.mixin.IntelMixinPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static dev.sodiumintel.DriverPlan.Feature.*;
import static dev.sodiumintel.IntelSettings.Mode.*;
import static org.junit.jupiter.api.Assertions.*;

class DriverPlanTest {
    private static final String MESA = "1.4.363 Intel open-source Mesa driver Mesa 26.3.3-arch1.1";
    private static final IntelSettings.Values AUTO_DEFAULTS = new IntelSettings.Values(true, false, AUTO, Map.of());

    private static Set<DriverPlan.Feature> mesaFeatures(DriverPlan.Feature... extras) {
        var features = EnumSet.of(COMPOSITE_ELISION, AMBIENT_PLAN, IRIS_VIEWS, EXTENDED_SHADER, DRAW_UNIFORMS, BINDING_PLAN, COMPACT_FOREST, ANV_TERRAIN, ANV_INPUT_PACING, ANV_SODIUM_TERRAIN, ANV_SUN_RAYS, ANV_BLOOM, ANV_DBAO, ANV_ASYNC_CULLING, ANV_PATRIX_CTM, ANV_CLOUDS, ANV_GEOMETRY);
        features.addAll(List.of(extras));
        return features;
    }

    private static IntelHardware.Profile intel(String driver) {
        return IntelHardware.identify("Intel", "Intel UHD Graphics 620", "Vulkan", driver,
                DeviceType.INTEGRATED, true);
    }

    private static String supportedVersion(String id) {
        return switch (id) {
            case "sodium" -> "0.9.4+mc26.3";
            case "iris" -> "1.12.3+mc26.3";
            case "io_github_douira_glsl-transformer" -> "3.0.0-pre3";
            default -> null;
        };
    }

    @Test
    void windowsSelectsExactlyTheLegacyHooksWithSupportedIris() throws Exception {
        var plan = DriverPlan.startup(AUTO_DEFAULTS, "Windows 11");
        var omitted = new HashSet<String>();
        var plugin = new IntelMixinPlugin(plan, omitted::add, DriverPlanTest::supportedVersion);
        var off = Set.of("AnvRenderPassKeysMixin", "AnvWorldResourcesMixin", "AnvTextureLookupMixin",
                "AnvParticleMixin", "AnvCollisionShapeMixin", "ContinuityPackMixin", "ContinuityPredicatesMixin",
                "ContinuityPredicatesFactoryMixin", "ContinuityQuadProcessorsMixin", "ContinuitySpriteMixin", "ContinuityResetMixin", "AnvGeometryGrowthMixin", "AnvPortalMixin", "AnvSodiumVariantMixin", "AnvSodiumShaderMixin", "AnvInputMixin", "AnvSubmitMixin", "GpuEncoderMixin", "GpuSubmissionMixin", "GpuQueueMixin", "GpuLayerMixin",
                "GpuShadowMixin", "GpuCompositeMixin", "ArenaGeometryGrowthMixin", "IrisBindProfileMixin",
                "IrisClearProfileMixin", "IrisComputePipelineTimingMixin", "IrisGraphicsPipelineTimingMixin",
                "IrisMipmapPipelineTimingMixin", "VulkanDevicePipelineCacheMixin", "VulkanRenderPassMixin",
                "VulkanRenderPipelineMixin");
        assertEquals(46, registry().size() - off.size());
        for (String name : registry()) {
            assertEquals(!off.contains(name), plugin.shouldApplyMixin("unused", "dev.sodiumintel.mixin." + name), name);
        }
        assertEquals(Set.of("AnvRenderPassKeysMixin", "AnvWorldResourcesMixin", "AnvTextureLookupMixin",
                "AnvParticleMixin", "AnvCollisionShapeMixin", "ContinuityPackMixin", "ContinuityPredicatesMixin",
                "ContinuityPredicatesFactoryMixin", "ContinuityQuadProcessorsMixin", "ContinuitySpriteMixin", "ContinuityResetMixin", "AnvGeometryGrowthMixin", "AnvPortalMixin", "AnvSodiumVariantMixin", "AnvSodiumShaderMixin", "AnvInputMixin", "AnvSubmitMixin"), omitted);
    }

    @Test
    void overridesNeverBypassIrisVersionChecks() {
        var settings = new IntelSettings.Values(true, false, LINUX_ANV, Map.of(
                BINDING_PLAN, true, SHADOW_PASS, true, CUTOUT_PREPASS, true, COMPOSITE_ELISION, true));
        var plan = DriverPlan.startup(settings, "Linux");
        for (String name : List.of("IrisVulkanShaderBindingsMixin", "IrisVulkanGraphicsPipelineMixin",
                "SodiumShadowDrawTrackMixin", "SodiumCutoutPrepassMixin", "IrisCompositePassElisionMixin")) {
            String qualified = "dev.sodiumintel.mixin." + name;
            assertTrue(new IntelMixinPlugin(plan, ignored -> {}, DriverPlanTest::supportedVersion)
                    .shouldApplyMixin("unused", qualified));
            assertFalse(new IntelMixinPlugin(plan, ignored -> {}, id -> "unsupported")
                    .shouldApplyMixin("unused", qualified));
        }
    }

    private static List<String> registry() throws Exception {
        try (var in = DriverPlanTest.class.getResourceAsStream("/sodium-intel.mixins.json")) {
            var entries = JsonParser.parseReader(new InputStreamReader(Objects.requireNonNull(in), StandardCharsets.UTF_8))
                    .getAsJsonObject().getAsJsonArray("client");
            return entries.asList().stream().map(e -> e.getAsString()).toList();
        }
    }

    @Test
    void autoRecognizesRealIntelDriverStringsAndKeepsWindowsDefaults() throws Exception {
        var boot = DriverPlan.startup(AUTO_DEFAULTS, "Windows 11");
        assertEquals(WINDOWS_WDDM, boot.mode());
        for (var driver : List.of("31.0.101.2141", "32.0.101.6732")) {
            var plan = intel(driver).resolvePlan(AUTO_DEFAULTS, boot);
            assertEquals(boot, plan);
            assertEquals(EnumSet.range(WDDM_DESTRUCTION, MESH_MEMORY), plan.enabled());
            for (var name : registry()) assertEquals(!name.startsWith("Anv") && !name.startsWith("Continuity"), plan.allowsMixin(name), name);
            assertThrows(UnsupportedOperationException.class, () -> plan.enabled().clear());
        }
        assertEquals(IntelHardware.DriverBranch.MESA_ANV, intel(MESA).driverBranch());
        assertEquals(IntelHardware.DriverBranch.MESA_ANV, intel("Vulkan 1.4.363 Intel open-source").driverBranch());
        var linux = DriverPlan.startup(AUTO_DEFAULTS, "Linux");
        assertEquals(LINUX_ANV, linux.mode());
        assertEquals(linux, intel(MESA).resolvePlan(AUTO_DEFAULTS, linux));
        assertFalse(linux.has(MESH_MEMORY));
        assertTrue(boot.has(MESH_MEMORY));
        assertTrue(DriverPlan.startup(AUTO_DEFAULTS.withChoice(MESH_MEMORY, IntelSettings.Choice.ON), "Linux")
                .has(MESH_MEMORY));
    }

    @Test
    void actualDriverMayVetoButNeverRetrofitMissingHooks() {
        var win = DriverPlan.startup(AUTO_DEFAULTS, "Windows 10");
        var mesa = intel(MESA).resolvePlan(AUTO_DEFAULTS, win);
        assertEquals(LINUX_ANV, mesa.mode());
        assertEquals(Set.of(COMPOSITE_ELISION, AMBIENT_PLAN, IRIS_VIEWS, EXTENDED_SHADER, DRAW_UNIFORMS, BINDING_PLAN, COMPACT_FOREST), mesa.enabled());
        var linux = DriverPlan.startup(AUTO_DEFAULTS, "Linux");
        var wddm = intel("31.0.101.2141").resolvePlan(AUTO_DEFAULTS, linux);
        assertEquals(WINDOWS_WDDM, wddm.mode());
        assertEquals(Set.of(COMPOSITE_ELISION, AMBIENT_PLAN, IRIS_VIEWS, EXTENDED_SHADER, DRAW_UNIFORMS, BINDING_PLAN, COMPACT_FOREST), wddm.enabled());
        assertEquals(LINUX_ANV, DriverPlan.startup(AUTO_DEFAULTS, "Darwin").mode());
    }

    @Test
    void linuxSelectionFiltersAllHotGroupsIncludingOptionalProfilers() throws Exception {
        var plan = DriverPlan.startup(AUTO_DEFAULTS, "Linux");
        var omitted = new HashSet<String>();
        var plugin = new IntelMixinPlugin(plan, omitted::add, DriverPlanTest::supportedVersion);
        var allowed = new HashSet<String>();
        for (String name : registry()) {
            if (plugin.shouldApplyMixin("unused", "dev.sodiumintel.mixin." + name)) allowed.add(name);
        }
        assertEquals(Set.of("FrontendGpuDeviceAccess", "ChunkBuilderMixin", "ChunkBuildBuffersMixin",
                "MeshTimeBufferMixin", "IrisCompositePassElisionMixin", "MakeUpShaderCompilerMixin",
                "AnvGeometryGrowthMixin", "AnvInputMixin", "AnvSubmitMixin", "AnvSodiumShaderMixin", "AnvSodiumVariantMixin",
                "IrisExtendedShaderMixin", "IrisExtendedShaderVariantMixin", "IrisDrawUniformMixin",
                "IrisUniformLayoutMixin", "IrisVulkanPackResourcesAccess", "IrisVulkanSamplerHeapAccess",
                "IrisVulkanSamplerHeapFrameMixin", "IrisVulkanShaderBindingsMixin",
                "AnvParticleMixin", "AnvCollisionShapeMixin", "AmbientSamplerAccess", "AmbientSystemAccess", "ClientAmbientParticlesMixin",
                "IrisColorViewsMixin", "IrisQualifierMixin", "IrisTexelMapMixin",
                "AnvRenderPassKeysMixin", "AnvWorldResourcesMixin", "AnvTextureLookupMixin",
                "IrisPhaseNameMixin", "IrisSamplerViewsMixin",
                "AnvPortalMixin", "CompactFallbackMixin"), allowed);
        assertEquals(mesaFeatures(), plan.enabled());
        assertFalse(plan.forDevice(true, false, false).has(COMPOSITE_ELISION));
        var disabled = AUTO_DEFAULTS;
        for (var feature : mesaFeatures()) disabled = disabled.withChoice(feature, IntelSettings.Choice.OFF);
        var clean = DriverPlan.startup(disabled, "Linux");
        assertTrue(clean.enabled().isEmpty());
        assertFalse(clean.allowsMixin("IrisCompositePassElisionMixin"));
        assertTrue(omitted.containsAll(List.of("DestructionQueueMixin",
                "MappedStagingBufferMixin", "ArenaAggregatorMixin", "TerrainUploadCaptureMixin",
                "FrameMetricsMixin", "VulkanCommandEncoderMixin")));
        assertFalse(omitted.contains("GpuEncoderMixin")); // diagnostic switch, not a platform veto
    }

    @Test
    void mesaAllocationPlansRespectIndividualVetoesAndLiveDevice() {
        for (var off : List.of(AMBIENT_PLAN, IRIS_VIEWS, EXTENDED_SHADER, DRAW_UNIFORMS, BINDING_PLAN, COMPACT_FOREST)) {
            var settings = AUTO_DEFAULTS.withChoice(off, IntelSettings.Choice.OFF);
            var boot = DriverPlan.startup(settings, "Linux");
            var live = intel(MESA).resolvePlan(settings, boot);
            assertFalse(live.has(off));
            assertTrue(live.has(off == AMBIENT_PLAN ? IRIS_VIEWS : AMBIENT_PLAN));
            assertTrue(live.has(ANV_INPUT_PACING));
            assertTrue(live.has(ANV_ASYNC_CULLING));
            assertTrue(boot.forDevice(true, false, false).enabled().isEmpty());
            assertTrue(boot.forDevice(false, false, true).enabled().isEmpty());
        }
    }

    @Test
    void manualProfileAndHardwareSafetyAreIndependent() {
        var safe = new IntelSettings.Values(true, false, LINUX_ANV, Map.of(WDDM_DESTRUCTION, true));
        var plan = DriverPlan.startup(safe, "Windows 11");
        assertEquals(LINUX_ANV, plan.mode());
        assertFalse(plan.has(WDDM_DESTRUCTION));
        assertFalse(plan.allowsMixin("DestructionQueueMixin"));
        var forced = new IntelSettings.Values(true, false, WINDOWS_WDDM, Map.of(BINDING_PLAN, false));
        var windows = intel(MESA).resolvePlan(forced, DriverPlan.startup(forced, "Linux"));
        assertEquals(WINDOWS_WDDM, windows.mode());
        assertFalse(windows.has(WDDM_DESTRUCTION));
        assertFalse(windows.has(BINDING_PLAN));
        assertTrue(windows.has(MAPPED_STAGING));
        assertFalse(windows.forDevice(false, false, false).has(WIND_PAUSE));
    }

    @Test
    void independentOverridesRespectSharedHooksAndExplicitVetoes() {
        var plan = DriverPlan.startup(new IntelSettings.Values(true, false, AUTO,
                Map.of(WIND_PAUSE, true, TERRAIN_BARRIERS, true, BINDING_PLAN, true, EXTENDED_SHADER, false)), "Linux");
        var expected = mesaFeatures(WIND_PAUSE, MAKEUP_LIGHT_WIND, TERRAIN_BARRIERS, BINDING_PLAN);
        expected.remove(EXTENDED_SHADER);
        assertEquals(expected, plan.enabled());
        for (String name : List.of("IrisShadowTrackerMixin", "SodiumRenderRegionWindMixin",
                "SodiumWindPauseRendererMixin", "IrisVulkanGraphicsPipelineMixin", "MakeUpShaderCompilerMixin",
                "IrisVulkanGraphicsShaderMixin", "VulkanCommandEncoderAccess", "VulkanCommandEncoderMixin",
                "MappedStagingBufferMixin", "IrisVulkanSamplerHeapAccess", "IrisVulkanSamplerHeapFrameMixin",
                "IrisVulkanPackResourcesAccess", "IrisVulkanShaderBindingsMixin")) {
            assertTrue(plan.allowsMixin(name), name);
        }
        for (String name : List.of("SodiumShadowDrawTrackMixin", "RegionStagingLifecycleMixin",
                "SodiumCutoutPrepassMixin", "DestructionQueueMixin", "IrisExtendedShaderMixin")) {
            assertFalse(plan.allowsMixin(name), name);
        }
        for (var flag : List.of(WIND_PAUSE, SHADOW_PASS, CUTOUT_PREPASS)) {
            var single = new IntelSettings.Values(true, false, AUTO, Map.of(flag, true));
            assertEquals(mesaFeatures(flag, MAKEUP_LIGHT_WIND), DriverPlan.startup(single, "Linux").enabled());
            var veto = new IntelSettings.Values(true, false, AUTO, Map.of(flag, true, MAKEUP_LIGHT_WIND, false));
            assertEquals(mesaFeatures(), DriverPlan.startup(veto, "Linux").enabled());
        }
    }

    @Test
    void threeStateOptionsCanRestoreInheritanceWithoutLosingOtherOverrides(@TempDir Path dir) throws Exception {
        var config = AUTO_DEFAULTS.withChoice(WIND_PAUSE, IntelSettings.Choice.ON)
                .withChoice(SHADOW_PASS, IntelSettings.Choice.OFF);
        assertEquals(IntelSettings.Choice.ON, config.choice(WIND_PAUSE));
        assertEquals(IntelSettings.Choice.OFF, config.choice(SHADOW_PASS));
        var restored = config.withChoice(WIND_PAUSE, IntelSettings.Choice.INHERIT);
        var file = dir.resolve("sodium-intel.properties");
        IntelSettings.save(file, restored);
        var loaded = IntelSettings.load(file);
        assertEquals(IntelSettings.Choice.INHERIT, loaded.choice(WIND_PAUSE));
        assertEquals(Map.of(SHADOW_PASS, false), loaded.overrides());
        assertFalse(DriverPlan.startup(loaded, "Linux").has(WIND_PAUSE));
        assertTrue(DriverPlan.startup(loaded, "Windows").has(WIND_PAUSE));
    }

    @Test
    void settingsRoundTripAndMigration(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("config/sodium-intel.properties");
        assertEquals(AUTO_DEFAULTS, IntelSettings.load(file));
        var flags = new EnumMap<DriverPlan.Feature, Boolean>(DriverPlan.Feature.class);
        for (var f : DriverPlan.Feature.values()) flags.put(f, f.ordinal() % 2 == 0);
        var settings = new IntelSettings.Values(false, true, LINUX_ANV, flags);
        flags.clear();
        assertEquals(DriverPlan.Feature.values().length, settings.overrides().size());
        IntelSettings.save(file, settings);
        assertEquals(settings, IntelSettings.load(file));
        Files.writeString(file, "stagingAwareScheduling=false\nintegratedWorkerHeadroom=true\n");
        assertEquals(new IntelSettings.Values(false, true, Mode.AUTO, Map.of()), IntelSettings.load(file));
        Files.writeString(file, "driverProfile=typo\noverride.WIND_PAUSE=invalid\noverride.DRAW_UNIFORMS=TRUE\n");
        var parsed = IntelSettings.load(file);
        assertEquals(AUTO, parsed.mode());
        assertEquals(Map.of(DRAW_UNIFORMS, true), parsed.overrides());
        var boot = DriverPlan.startup(parsed, "Linux");
        IntelSettings.save(file, new IntelSettings.Values(true, false, WINDOWS_WDDM, Map.of()));
        assertEquals(mesaFeatures(DRAW_UNIFORMS), boot.enabled());
        assertEquals(WINDOWS_WDDM, DriverPlan.startup(IntelSettings.load(file), "Linux").mode());
    }

    @Test
    void geometryChoicesAreIndependentPersistentAndBackwardCompatible(@TempDir Path dir) throws Exception {
        var path = dir.resolve("sodium-intel.properties");
        Files.writeString(path, "override.FACE_CACHE=true\n");
        assertEquals(IntelSettings.Choice.ON, IntelSettings.load(path).choice(FACE_CULLING_CACHE));
        for (var face : IntelSettings.Choice.values()) for (var forest : IntelSettings.Choice.values()) {
            var values = AUTO_DEFAULTS.withChoice(FACE_CULLING_CACHE, face).withChoice(COMPACT_FOREST, forest);
            IntelSettings.save(path, values);
            assertEquals(values, IntelSettings.load(path));
            assertFalse(Files.readString(path).contains("override.FACE_CACHE="));
            for (String os : List.of("Linux", "Windows 11")) {
                var plan = DriverPlan.startup(values, os);
                boolean windows = os.startsWith("Windows");
                var plugin = new IntelMixinPlugin(plan, ignored -> {}, DriverPlanTest::supportedVersion);
                boolean enabled = face == IntelSettings.Choice.ON || (windows && face == IntelSettings.Choice.INHERIT);
                assertEquals(enabled, plugin.shouldApplyMixin("unused", "dev.sodiumintel.mixin.TerrainFaceCacheMixin"));
                assertEquals(enabled, plugin.shouldApplyMixin("unused", "dev.sodiumintel.mixin.ChunkRenderListFaceCacheMixin"));
                assertEquals(!windows || forest != IntelSettings.Choice.OFF,
                        plugin.shouldApplyMixin("unused", "dev.sodiumintel.mixin.CompactFallbackMixin"));
            }
        }
    }

    @Test
    void mesaProbeKeepsExplicitShaderAndGeometryOverrides() {
        for (var feature : List.of(MAKEUP_LIGHT_WIND, WIND_PAUSE, SHADOW_PASS, CUTOUT_PREPASS,
                COMPOSITE_ELISION, FACE_CULLING_CACHE, COMPACT_FOREST)) {
            var values = AUTO_DEFAULTS.withChoice(feature, IntelSettings.Choice.ON);
            var plan = DriverPlan.startup(values, "Linux");
            var detected = intel(MESA).resolvePlan(values, plan);
            assertEquals(LINUX_ANV, detected.mode());
            assertTrue(detected.has(feature));
            assertFalse(detected.has(WDDM_DESTRUCTION));
            assertFalse(detected.has(MAPPED_STAGING));
        }
    }

    @Test
    void anvTerrainNeverRunsOnWddmEvenWithManualOverride() {
        var request = AUTO_DEFAULTS.withChoice(ANV_TERRAIN, IntelSettings.Choice.ON);
        var windows = DriverPlan.startup(request, "Windows 11");
        assertFalse(windows.has(ANV_TERRAIN));
        assertEquals(DriverPlan.startup(AUTO_DEFAULTS, "Windows 11"), windows);
        var linux = DriverPlan.startup(request, "Linux");
        assertTrue(linux.has(ANV_TERRAIN));
        assertTrue(linux.allowsMixin("MakeUpShaderCompilerMixin"));
        assertFalse(linux.allowsMixin("IrisVulkanGraphicsPipelineMixin"));
        assertFalse(linux.has(MAKEUP_LIGHT_WIND));
        assertFalse(linux.forDevice(true, true, false).has(ANV_TERRAIN));
        assertFalse(linux.forDevice(true, false, false).has(ANV_TERRAIN));
        assertFalse(linux.forDevice(false, false, true).has(ANV_TERRAIN));
        assertTrue(intel(MESA).resolvePlan(request, linux).has(ANV_TERRAIN));
    }

    @Test
    void packHooksNeedAllThreeDependenciesAndExactContinuity() throws Exception {
        var versions = Map.of("continuity", "3.0.1+26.3", "entity_texture_features", "7.2.11",
                "entity_model_features", "3.3.17");
        var linux = DriverPlan.startup(AUTO_DEFAULTS, "Linux");
        var disabled = DriverPlan.startup(AUTO_DEFAULTS.withChoice(ANV_PATRIX_CTM, IntelSettings.Choice.OFF), "Linux");
        for (String name : registry()) {
            if (!name.startsWith("Continuity")) continue;
            var actual = new HashMap<>(versions);
            if (name.equals("ContinuitySpriteMixin")) actual.put("fabric-renderer-api-v1", "17.0.23+79385d0b5d");
            var hook = "dev.sodiumintel.mixin." + name;
            assertTrue(new IntelMixinPlugin(linux, ignored -> {}, actual::get).shouldApplyMixin("", hook));
            assertFalse(new IntelMixinPlugin(disabled, ignored -> {}, actual::get).shouldApplyMixin("", hook));
            for (String missing : actual.keySet()) {
                assertFalse(new IntelMixinPlugin(linux, ignored -> {}, id -> id.equals(missing) ? null : actual.get(id))
                        .shouldApplyMixin("", hook));
            }
            assertFalse(new IntelMixinPlugin(linux, ignored -> {}, id -> "3.0.2+26.3").shouldApplyMixin("", hook));
        }
    }

    @Test
    void ecoIsOptInAndWorksIndependentlyOfVulkanTiming() {
        assertFalse(DriverPlan.startup(AUTO_DEFAULTS, "Linux").has(ANV_GPU_ECO));
        var eco = AUTO_DEFAULTS.withChoice(ANV_GPU_ECO, IntelSettings.Choice.ON)
                .withChoice(ANV_INPUT_PACING, IntelSettings.Choice.OFF);
        var linux = DriverPlan.startup(eco, "Linux");
        assertTrue(linux.allowsMixin("AnvInputMixin"));
        assertFalse(linux.allowsMixin("AnvSubmitMixin"));
        assertFalse(DriverPlan.startup(eco, "Windows").has(ANV_GPU_ECO));
        assertFalse(linux.forDevice(true, true, false).has(ANV_GPU_ECO));
    }

    @Test
    void inputHooksArePairedAndExclusiveToAnv() {
        var request = AUTO_DEFAULTS.withChoice(ANV_INPUT_PACING, IntelSettings.Choice.ON);
        var windows = DriverPlan.startup(request, "Windows 11");
        var linux = DriverPlan.startup(request, "Linux");
        for (String hook : List.of("AnvInputMixin", "AnvSubmitMixin")) {
            assertTrue(linux.allowsMixin(hook));
            assertFalse(windows.allowsMixin(hook));
            assertFalse(linux.forDevice(false, false, true).allowsMixin(hook));
            assertFalse(linux.forDevice(true, true, false).allowsMixin(hook));
            assertFalse(linux.forDevice(true, false, false).allowsMixin(hook));
            assertFalse(DriverPlan.startup(request.withChoice(ANV_INPUT_PACING, IntelSettings.Choice.OFF),
                    "Linux").allowsMixin(hook));
        }
    }

    @Test
    void mesaTerrainAndCompositeAreIndependentlyReversible(@TempDir Path dir) throws Exception {
        var path = dir.resolve("sodium-intel.properties");
        for (boolean terrain : List.of(true, false)) for (boolean composite : List.of(true, false)) {
            var config = new IntelSettings.Values(true, false, AUTO,
                    Map.of(ANV_TERRAIN, terrain, COMPOSITE_ELISION, composite, ANV_SUN_RAYS, false, ANV_BLOOM, false, ANV_DBAO, false, ANV_CLOUDS, false));
            IntelSettings.save(path, config);
            var loaded = IntelSettings.load(path);
            var linux = intel(MESA).resolvePlan(loaded, DriverPlan.startup(loaded, "Linux"));
            assertEquals(terrain, linux.allowsMixin("MakeUpShaderCompilerMixin"));
            assertEquals(composite, linux.allowsMixin("IrisCompositePassElisionMixin"));
            assertFalse(linux.has(FRAME_CAPTURE));
            assertFalse(linux.has(WDDM_DESTRUCTION));
            var win = DriverPlan.startup(loaded, "Windows 11");
            assertFalse(win.has(ANV_TERRAIN));
            assertEquals(composite, win.has(COMPOSITE_ELISION));
        }
    }

    @Test
    void asyncVisibilityAndFallbackCollectorHaveIndependentPermissions() {
        for (boolean async : List.of(true, false)) for (boolean fallback : List.of(true, false)) {
            var settings = new IntelSettings.Values(true, false, AUTO, Map.of(ANV_ASYNC_CULLING, async, COMPACT_FOREST, fallback));
            var plan = DriverPlan.startup(settings, "Linux");
            var current = new IntelMixinPlugin(plan, ignored -> {}, id -> id.equals("sodium") ? supportedVersion(id) : null);
            var previous = new IntelMixinPlugin(plan, ignored -> {}, id -> "0.9.3+mc26.3");
            assertEquals(async || fallback, current.shouldApplyMixin("ignored", "dev.sodiumintel.mixin.CompactFallbackMixin"));
            assertEquals(async, current.shouldApplyMixin("ignored", "dev.sodiumintel.mixin.AnvPortalMixin"));
            assertEquals(fallback, plan.has(COMPACT_FOREST));
            assertEquals(async, plan.forDevice(true, false, true).has(ANV_ASYNC_CULLING));
            assertFalse(plan.forDevice(true, true, false).has(ANV_ASYNC_CULLING));
            assertFalse(plan.forDevice(false, false, true).has(ANV_ASYNC_CULLING));
            assertFalse(DriverPlan.startup(settings, "Windows 11").has(ANV_ASYNC_CULLING));
            for (String hook : List.of("CompactFallbackMixin", "AnvPortalMixin"))
                assertFalse(previous.shouldApplyMixin("ignored", "dev.sodiumintel.mixin." + hook));
        }
    }

    @Test
    void mesaSodiumRequiresKnownRendererButWorksWithoutIris() {
        var settings = AUTO_DEFAULTS.withChoice(ANV_SODIUM_TERRAIN, IntelSettings.Choice.ON);
        var plan = DriverPlan.startup(settings, "Linux");
        var sodiumOnly = new IntelMixinPlugin(plan, ignored -> {}, id -> id.equals("sodium") ? supportedVersion(id) : null);
        var previous = new IntelMixinPlugin(plan, ignored -> {}, id -> "0.9.3+mc26.3");
        for (String hook : List.of("AnvSodiumShaderMixin", "AnvSodiumVariantMixin")) {
            assertTrue(sodiumOnly.shouldApplyMixin("test", "dev.sodiumintel.mixin." + hook));
            assertFalse(previous.shouldApplyMixin("test", "dev.sodiumintel.mixin." + hook));
            assertFalse(DriverPlan.startup(settings, "Windows 11").allowsMixin(hook));
            assertFalse(plan.forDevice(false, false, true).allowsMixin(hook));
            assertFalse(plan.forDevice(true, true, false).allowsMixin(hook));
            assertFalse(plan.forDevice(true, false, false).allowsMixin(hook));
            assertFalse(DriverPlan.startup(settings.withChoice(ANV_SODIUM_TERRAIN, IntelSettings.Choice.OFF),
                    "Linux").allowsMixin(hook));
        }
    }

    @Test
    void mesaPostIndependentOfTerrainAndVersionGated() {
        var settings = AUTO_DEFAULTS.withChoice(ANV_TERRAIN, IntelSettings.Choice.OFF)
                .withChoice(ANV_DBAO, IntelSettings.Choice.OFF)
                .withChoice(ANV_CLOUDS, IntelSettings.Choice.OFF)
                .withChoice(ANV_BLOOM, IntelSettings.Choice.OFF)
                .withChoice(ANV_SUN_RAYS, IntelSettings.Choice.ON);
        var plan = DriverPlan.startup(settings, "Linux");
        String hook = "dev.sodiumintel.mixin.MakeUpShaderCompilerMixin";
        assertTrue(new IntelMixinPlugin(plan, ignored -> {}, DriverPlanTest::supportedVersion)
                .shouldApplyMixin("test", hook));
        assertFalse(new IntelMixinPlugin(plan, ignored -> {}, id -> "1.12.2+mc26.3")
                .shouldApplyMixin("test", hook));
        assertFalse(DriverPlan.startup(settings, "Windows 11").has(ANV_SUN_RAYS));
        assertFalse(plan.forDevice(false, false, true).has(ANV_SUN_RAYS));
        assertFalse(plan.forDevice(true, true, false).has(ANV_SUN_RAYS));
        assertFalse(plan.forDevice(true, false, false).has(ANV_SUN_RAYS));
        assertFalse(DriverPlan.startup(settings.withChoice(ANV_SUN_RAYS, IntelSettings.Choice.OFF),
                "Linux").allowsMixin("MakeUpShaderCompilerMixin"));
    }
}
