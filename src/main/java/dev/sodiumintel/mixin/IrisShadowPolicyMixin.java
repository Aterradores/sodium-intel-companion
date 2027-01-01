package dev.sodiumintel.mixin;

import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.IntelSettings;
import dev.sodiumintel.DriverPlan;
import dev.sodiumintel.ShadowPassPolicy;
import net.irisshaders.iris.shaderpack.loading.ProgramArrayId;
import net.irisshaders.iris.shaderpack.loading.ProgramId;
import net.irisshaders.iris.shaderpack.programs.ComputeSource;
import net.irisshaders.iris.shaderpack.programs.ProgramSet;
import net.irisshaders.iris.shaderpack.programs.ProgramSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.IrisRenderingPipeline", remap = false)
abstract class IrisShadowPolicyMixin {
    @Inject(method = "<init>(Lnet/irisshaders/iris/shaderpack/programs/ProgramSet;)V", at = @At("HEAD"), require = 0)
    private static void sodiumIntel$evaluateShadowPolicy(ProgramSet programSet, CallbackInfo ci) {
        if (programSet == null || !IntelSettings.startup().has(DriverPlan.Feature.SHADOW_PASS)) {
            ShadowPassPolicy.reset();
            return;
        }
        var shadow = programSet.get(ProgramId.Shadow);
        boolean hasShadow = shadow.isPresent() && shadow.get().isValid();
        boolean anyBlendOverride = sodiumIntel$hasShadowBlendOverride(programSet, ProgramId.Shadow)
                || sodiumIntel$hasShadowBlendOverride(programSet, ProgramId.ShadowSolid)
                || sodiumIntel$hasShadowBlendOverride(programSet, ProgramId.ShadowCutout)
                || sodiumIntel$hasShadowBlendOverride(programSet, ProgramId.ShadowWater);
        String finalFrag = programSet.get(ProgramId.Final)
                .flatMap(ProgramSource::getFragmentSource).orElse(null);
        String[] deferredFrags = sodiumIntel$extractFrags(programSet.getComposite(ProgramArrayId.Deferred));
        String[] compositeFrags = sodiumIntel$extractFrags(programSet.getComposite(ProgramArrayId.Composite));
        ProgramSource[] shadowComp = programSet.getComposite(ProgramArrayId.ShadowComposite);
        String[] shadowCompFrags = sodiumIntel$extractFrags(shadowComp);
        String[] additionalSources = sodiumIntel$collectAdditionalReaderSources(programSet);
        boolean hasShadowComp = sodiumIntel$hasAnyValid(shadowComp);
        boolean hasShadowCompute = sodiumIntel$hasAnyCompute(programSet.getShadowCompute())
                || sodiumIntel$hasAnyCompute2D(programSet.getCompute(ProgramArrayId.ShadowComposite));
        boolean depthSamplersEqual = sodiumIntel$shadowDepthSamplersEqual(programSet);

        boolean depthOnlySafe = ShadowPassPolicy.evaluateShadowColor0OnlyForTranslucent(
                hasShadow, anyBlendOverride, finalFrag, deferredFrags, compositeFrags, shadowCompFrags,
                additionalSources, hasShadowCompute);
        String[] gbufferFrags = sodiumIntel$collectGbufferFrags(programSet);
        boolean shadowColor0CompletelyUnused = depthOnlySafe
                && ShadowPassPolicy.evaluateShadowColor0OnlyForTranslucent(
                        hasShadow, anyBlendOverride, null, null, null, null, gbufferFrags, hasShadowCompute);
        ShadowPassPolicy.configurePack(depthOnlySafe, shadowColor0CompletelyUnused,
                hasShadowComp || hasShadowCompute, depthSamplersEqual);
        if (depthOnlySafe) {
            IntelCompanion.LOGGER.info("ShadowPassPolicy: shadowcolor0 proven unused by opaque/cutout shadow casters (depth-only eligible, completelyUnused={}, depthSamplersEqual={})",
                    shadowColor0CompletelyUnused, depthSamplersEqual);
        }
    }

    @Inject(method = "beginLevelRendering()V", at = @At("HEAD"), require = 0)
    private void sodiumIntel$beginFrameResetShadowState(CallbackInfo ci) {
        ShadowPassPolicy.beginFrame();
    }

    @Inject(method = "destroy()V", at = @At("TAIL"), require = 0)
    private void sodiumIntel$resetShadowPolicy(CallbackInfo ci) {
        ShadowPassPolicy.reset();
    }

    @Unique
    private static boolean sodiumIntel$shadowDepthSamplersEqual(ProgramSet set) {
        var directives = set.getPackDirectives();
        if (directives == null || directives.getShadowDirectives() == null) return false;
        var settings = directives.getShadowDirectives().getDepthSamplingSettings();
        if (settings == null || settings.size() < 2) return false;
        var s0 = settings.get(0);
        var s1 = settings.get(1);
        return s0.getMipmap() == s1.getMipmap()
                && s0.getHardwareFiltering() == s1.getHardwareFiltering()
                && s0.getNearest() == s1.getNearest();
    }

    @Unique
    private static String[] sodiumIntel$collectAdditionalReaderSources(ProgramSet set) {
        var list = new java.util.ArrayList<String>();
        for (ProgramArrayId id : new ProgramArrayId[]{ProgramArrayId.Setup, ProgramArrayId.Begin, ProgramArrayId.Prepare}) {
            ProgramSource[] progs = set.getComposite(id);
            if (progs != null) {
                for (ProgramSource src : progs) {
                    if (src != null && src.isValid()) {
                        src.getFragmentSource().ifPresent(list::add);
                    }
                }
            }
        }
        for (ProgramArrayId id : ProgramArrayId.values()) {
            ComputeSource[][] computes = set.getCompute(id);
            if (computes != null) {
                for (ComputeSource[] row : computes) {
                    if (row == null) continue;
                    for (ComputeSource c : row) {
                        if (c != null) c.getSource().ifPresent(list::add);
                    }
                }
            }
        }
        return list.isEmpty() ? null : list.toArray(new String[0]);
    }

    @Unique
    private static String[] sodiumIntel$collectGbufferFrags(ProgramSet set) {
        var list = new java.util.ArrayList<String>();
        for (ProgramId id : ProgramId.values()) {
            if (id == ProgramId.Shadow || id == ProgramId.ShadowSolid
                    || id == ProgramId.ShadowCutout || id == ProgramId.ShadowWater) {
                continue;
            }
            set.get(id).filter(ProgramSource::isValid)
                    .flatMap(ProgramSource::getFragmentSource)
                    .ifPresent(list::add);
        }
        return list.isEmpty() ? null : list.toArray(new String[0]);
    }

    @Unique
    private static boolean sodiumIntel$hasShadowBlendOverride(ProgramSet set, ProgramId id) {
        return set.get(id)
                .map(src -> src.getDirectives().getBlendModeOverride()
                        .map(ov -> ov != net.irisshaders.iris.gl.blending.BlendModeOverride.OFF && ov.blendMode() != null)
                        .orElse(false)
                        || !src.getDirectives().getBufferBlendOverrides().isEmpty())
                .orElse(false);
    }

    @Unique
    private static String[] sodiumIntel$extractFrags(ProgramSource[] sources) {
        if (sources == null || sources.length == 0) return null;
        String[] out = new String[sources.length];
        for (int i = 0; i < sources.length; i++) {
            if (sources[i] != null && sources[i].isValid()) {
                out[i] = sources[i].getFragmentSource().orElse(null);
            }
        }
        return out;
    }

    @Unique
    private static boolean sodiumIntel$hasAnyValid(ProgramSource[] sources) {
        if (sources == null) return false;
        for (ProgramSource src : sources) {
            if (src != null && src.isValid()) return true;
        }
        return false;
    }

    @Unique
    private static boolean sodiumIntel$hasAnyCompute(ComputeSource[] computes) {
        if (computes == null) return false;
        for (ComputeSource c : computes) {
            if (c != null && c.getSource().isPresent()) return true;
        }
        return false;
    }

    @Unique
    private static boolean sodiumIntel$hasAnyCompute2D(ComputeSource[][] computes) {
        if (computes == null) return false;
        for (ComputeSource[] row : computes) {
            if (sodiumIntel$hasAnyCompute(row)) return true;
        }
        return false;
    }
}
