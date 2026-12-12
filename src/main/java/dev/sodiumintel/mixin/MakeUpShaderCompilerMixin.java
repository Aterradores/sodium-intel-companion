package dev.sodiumintel.mixin;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.IntelHardware;
import dev.sodiumintel.MakeUpShaderPolicy;
import dev.sodiumintel.MakeUpLightWind;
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
    @Unique private static final Set<String> sodiumIntel$dumpedKinds = ConcurrentHashMap.newKeySet();
    @Unique private static final AtomicBoolean sodiumIntel$aoGuardLogged = new AtomicBoolean();

    @Unique private static final boolean sodiumIntel$lightWind = !Boolean.getBoolean("sodiumintel.disableLightWind");
    @Unique private static final Set<MakeUpLightWind.Stage> sodiumIntel$loggedStages = ConcurrentHashMap.newKeySet();

    @ModifyVariable(method = "compile(Ljava/lang/String;Lnet/irisshaders/iris/pipeline/transform/PatchShaderType;Ljava/lang/String;)Ljava/nio/ByteBuffer;",
            at = @At("HEAD"), argsOnly = true, ordinal = 1, require = 0)
    private String sodiumIntel$optimizeMakeUp(String source) {
        boolean ao = source.contains("dbao") && source.contains("final_ao");
        if (!sodiumIntel$dumpMakeUpShaders && (!sodiumIntel$compatibleShaderOptimizations
                || sodiumIntel$disableCompatibleShaderOptimizations || !sodiumIntel$supportedIrisVersion
                || (!ao && (!sodiumIntel$lightWind || !MakeUpLightWind.candidate(source))))) return source;
        var device = RenderSystem.tryGetDevice();
        if (device == null) return source;
        var profile = IntelHardware.identifyDevice(device);
        if (!profile.intelVulkan()) return source;
        if (sodiumIntel$dumpMakeUpShaders) sodiumIntel$dumpShader(source);
        if (!sodiumIntel$compatibleShaderOptimizations
                || sodiumIntel$disableCompatibleShaderOptimizations
                || !sodiumIntel$supportedIrisVersion) return source;
        if (!ao) {
            String result = MakeUpLightWind.optimize(source, sodiumIntel$lightWind, profile.isWindowsWddm());
            if (result != source) {
                var stage = MakeUpLightWind.identify(source);
                if (sodiumIntel$loggedStages.add(stage)) {
                    IntelCompanion.LOGGER.info("MakeUp 9.6b LightWind {} applied on Intel Vulkan (exact GLSL)", stage);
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
