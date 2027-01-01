package dev.sodiumintel.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.sodiumintel.ComplementaryPolicy;
import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.IntelHardware;
import dev.sodiumintel.AnvMakeUp;
import dev.sodiumintel.AnvColorMips;
import dev.sodiumintel.AnvClouds;
import dev.sodiumintel.LowTerrain;
import dev.sodiumintel.AnvLowSampling;
import static dev.sodiumintel.DriverPlan.Feature.*;
import dev.sodiumintel.MakeUpShaderPolicy;
import dev.sodiumintel.MakeUpLightWind;
import dev.sodiumintel.ShadowPassPolicy;
import net.fabricmc.loader.api.FabricLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.vulkan.VulkanShaderCompiler", remap = false)
abstract class MakeUpShaderCompilerMixin {
    @Unique private static final boolean sodiumIntel$compatibleShaderOptimizations = Boolean.parseBoolean(
            System.getProperty("sodiumintel.compatibleShaderOptimizations",
                    System.getProperty("sodiumintel.experimental.makeUpFps", "true")));
    @Unique private static final boolean sodiumIntel$disableCompatibleShaderOptimizations =
            Boolean.getBoolean("sodiumintel.disableCompatibleShaderOptimizations");
    @Unique private static final boolean sodiumIntel$supportedIrisVersion = FabricLoader.getInstance()
            .getModContainer("iris")
            .map(container -> MakeUpShaderPolicy.isSupportedIrisVersion(container.getMetadata().getVersion().getFriendlyString()))
            .orElse(false);
    @Unique private static final boolean sodiumIntel$dumpMakeUpShaders =
            Boolean.getBoolean("sodiumintel.diagnostics.dumpMakeUpShaders");
    @Unique private static final boolean sodiumIntel$dumpAllShaders =
            Boolean.getBoolean("sodiumintel.diagnostics.dumpAllShaders");
    @Unique private static final Set<String> sodiumIntel$dumpedKinds = ConcurrentHashMap.newKeySet();
    @Unique private static final AtomicBoolean sodiumIntel$aoGuardLogged = new AtomicBoolean();

    @Unique private static final boolean sodiumIntel$lightWind = !Boolean.getBoolean("sodiumintel.disableLightWind");
    @Unique private static final Set<MakeUpLightWind.Stage> sodiumIntel$loggedStages = ConcurrentHashMap.newKeySet();
    @Unique private static final Set<ComplementaryPolicy.Stage> sodiumIntel$loggedCompStages = ConcurrentHashMap.newKeySet();

    @ModifyVariable(method = "compile(Ljava/lang/String;Lnet/irisshaders/iris/pipeline/transform/PatchShaderType;Ljava/lang/String;)Ljava/nio/ByteBuffer;",
            at = @At("HEAD"), argsOnly = true, ordinal = 1, require = 0)
    private String sodiumIntel$optimizeMakeUp(String source) {
        boolean colorMips = source.contains("void finishMipmaps(") && IntelHardware.allows(ANV_BLOOM);
        boolean taa = source.contains("vec3 fastTaa(") && IntelHardware.allows(ANV_BLOOM);
        boolean bloom = source.contains("vec3 iris_heapFunction_mipmap_bloom_0_SAMPLER2D(")
                && IntelHardware.allows(ANV_BLOOM);
        boolean ao = source.contains("dbao") && source.contains("final_ao");
        boolean water = source.contains("vec3 water_shader(");
        boolean clouds = source.contains("vec3 get_cloud(")
                && source.contains(water ? "skyColorReflect = get_cloud(" : "blockColor.rgb = get_cloud(");
        boolean sunRays = source.contains("float ssGodrays(");
        boolean anvTerrain = (source.contains("float get_shadow(") || source.contains("waveOffsetClip")) && source.contains("u_TexCoordShrink")
                && IntelHardware.allows(ANV_TERRAIN);
        boolean makeUpCand = sodiumIntel$lightWind && (MakeUpLightWind.candidate(source)
                || (source.contains("is_noshadow") && source.contains("u_TexCoordShrink")));
        boolean compCand = ComplementaryPolicy.candidate(source);
        if (!sodiumIntel$dumpMakeUpShaders && !sodiumIntel$dumpAllShaders && (!sodiumIntel$compatibleShaderOptimizations
                || sodiumIntel$disableCompatibleShaderOptimizations || !sodiumIntel$supportedIrisVersion
                || (!colorMips && !taa && !bloom && !ao && !makeUpCand && !compCand && !anvTerrain && !sunRays && !clouds))) return source;
        var device = RenderSystem.tryGetDevice();
        if (device == null) return source;
        var profile = IntelHardware.identifyDevice(device);
        if (!profile.intelVulkan()) return source;
        if (sodiumIntel$dumpAllShaders) sodiumIntel$dumpAnyShader(source);
        if (sodiumIntel$dumpMakeUpShaders) sodiumIntel$dumpShader(source);
        if (!sodiumIntel$compatibleShaderOptimizations
                || sodiumIntel$disableCompatibleShaderOptimizations
                || !sodiumIntel$supportedIrisVersion) return source;
        if (colorMips && IntelHardware.anvShaders() && IntelHardware.allows(device, ANV_BLOOM)) {
            String result = AnvColorMips.optimize(source);
            if (result != source) IntelCompanion.LOGGER.info("ANV color mip applied ({})",
                    source.contains("SpdDownsample(") ? "even" : "area");
            return result;
        }
        if (taa && IntelHardware.anvShaders() && IntelHardware.allows(device, ANV_BLOOM)) {
            String result = AnvLowSampling.temporal(source);
            if (result != source) IntelCompanion.LOGGER.info("ANV Low TAA applied");
            return result;
        }
        String sampled = source;
        if ((bloom || ao) && IntelHardware.anvShaders() && IntelHardware.allows(device, ao ? ANV_DBAO : ANV_BLOOM)) {
            boolean quads = !ao && IntelHardware.fragmentQuads(device);
            sampled = AnvLowSampling.optimize(source, ao, quads);
            if (sampled != source) {
                IntelCompanion.LOGGER.info(ao ? "ANV Low ambient applied"
                        : quads ? "ANV Low bloom applied (9.6b, 12 taps per quad)"
                        : "ANV Low bloom applied (9.6b, 12 taps)");
            }
        }
        if (clouds && IntelHardware.anvShaders()) {
            sampled = AnvClouds.optimize(source, sampled, water, IntelHardware.allows(device, ANV_CLOUDS));
        }
        if (sampled != source) return sampled;
        // Medium is also recognized by the older LightWind path. Resolve all ANV
        // ray programs here so an explicit opt-out cannot fall through to it.
        if (sunRays && IntelHardware.anvShaders()) {
            if (!IntelHardware.allows(device, ANV_SUN_RAYS)) return source;
            String rays = MakeUpLightWind.optimizeAnvRays(source);
            if (rays != source) {
                IntelCompanion.LOGGER.info("ANV MakeUp sun rays applied (9.6b, zero-weight guard)");
            }
            return rays;
        }
        if (anvTerrain && IntelHardware.anvShaders() && IntelHardware.allows(device, ANV_TERRAIN)) {
            String low = LowTerrain.optimize(source);
            if (low != source) {
                IntelCompanion.LOGGER.info("ANV Low terrain applied ({})", source.contains("waveOffsetClip")
                        ? "vertex" : source.contains("iris_FragData0.a >") ? "cutout" : "solid");
                if (source.contains("iris_FragData0.a >") && source.contains("materialGloss("))
                    IntelCompanion.LOGGER.info("ANV terrain applied (9.6b low, cutout=true, early fog, PCF4)");
                return low;
            }
            String terrain = AnvMakeUp.terrain(source);
            if (terrain != source) {
                IntelCompanion.LOGGER.info("ANV terrain applied (9.6b {}, cutout=true, early fog, PCF4)",
                        !terrain.contains("materialGloss(") ? "custom"
                                : terrain.contains("const uint shadowtex1 = 15u;") ? "balanced" : "low");
                return terrain;
            }
        }
        if (ao && !compCand) {
            if (!IntelHardware.allows(device, AO)) return source;
        } else if (!IntelHardware.allows(device, MAKEUP_LIGHT_WIND)) {
            return source;
        }
        if (compCand) {
            boolean depthOnly = IntelHardware.allows(device, SHADOW_PASS) && ShadowPassPolicy.allowDepthOnlyComplementaryShadow();
            String result = ComplementaryPolicy.optimize(source, true, true, depthOnly);
            if (result != source) {
                var stage = ComplementaryPolicy.identify(source);
                if (stage != null && sodiumIntel$loggedCompStages.add(stage)) {
                    IntelCompanion.LOGGER.info("Complementary v4.7.2 High {} applied on Intel Vulkan (exact GLSL{})",
                            stage, (depthOnly && (stage == ComplementaryPolicy.Stage.SHADOW_SOLID || stage == ComplementaryPolicy.Stage.SHADOW_CUTOUT)) ? ", depth-only" : "");
                }
            }
            return result;
        }
        if (!ao) {
            boolean depthOnly = IntelHardware.allows(device, SHADOW_PASS) && ShadowPassPolicy.allowDepthOnlyMakeUpShadow();
            if (makeUpCand && IntelHardware.anvShaders()) {
                String custom = AnvMakeUp.optimize(source, depthOnly);
                if (custom != source) return custom;
            }
            String result = MakeUpLightWind.optimize(source, sodiumIntel$lightWind, true, depthOnly);
            if (result != source) {
                var stage = MakeUpLightWind.identify(source);
                if (sodiumIntel$loggedStages.add(stage)) {
                    IntelCompanion.LOGGER.info("MakeUp 9.6b LightWind {} applied on Intel Vulkan (exact GLSL{})",
                            stage, (depthOnly && (stage == MakeUpLightWind.Stage.SHADOW_SOLID || stage == MakeUpLightWind.Stage.SHADOW_CUTOUT)) ? ", depth-only" : "");
                }
            }
            return result;
        }
        String optimized = MakeUpShaderPolicy.optimizeAo(source);
        if (optimized != source && sodiumIntel$aoGuardLogged.compareAndSet(false, true)) {
            IntelCompanion.LOGGER.info("MakeUp 9.6b inactive-weight AO guard applied (exact shader fingerprint)");
        }
        return optimized;
    }

    @Unique
    private static void sodiumIntel$dumpAnyShader(String source) {
        String key = "all-" + Integer.toHexString(source.replace("\r\n", "\n").hashCode()) + "-" + source.length();
        if (!sodiumIntel$dumpedKinds.add(key)) return;
        var directory = FabricLoader.getInstance().getGameDir().resolve("sodium-intel-shader-dumps");
        var file = directory.resolve(key + ".glsl");
        try {
            Files.createDirectories(directory);
            Files.writeString(file, source, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        } catch (IOException error) {
            IntelCompanion.LOGGER.warn("Could not save shader diagnostic {}", file, error);
        }
    }

    @Unique
    private static void sodiumIntel$dumpShader(String source) {
        String kind = MakeUpLightWind.candidate(source)
                ? "lightwind-" + Integer.toHexString(source.hashCode()) : MakeUpShaderPolicy.diagnosticKind(source);
        if (kind == null || !sodiumIntel$dumpedKinds.add(kind)) return;
        var directory = FabricLoader.getInstance().getGameDir().resolve("sodium-intel-shader-dumps");
        var file = directory.resolve(kind + ".glsl");
        try {
            Files.createDirectories(directory);
            Files.writeString(file, source, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            IntelCompanion.LOGGER.info("MakeUp shader diagnostic saved {} | dbao={} | ld={} | ssGodrays={}", file,
                    MakeUpShaderPolicy.functionFingerprint(source, "dbao"),
                    MakeUpShaderPolicy.functionFingerprint(source, "ld"),
                    MakeUpShaderPolicy.functionFingerprint(source, "ssGodrays"));
        } catch (IOException error) {
            IntelCompanion.LOGGER.warn("Could not save MakeUp shader diagnostic {}", file, error);
        }
    }
}
