package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.sodiumintel.ComplementaryPolicy;
import dev.sodiumintel.CutoutPrepassPolicy;
import dev.sodiumintel.FastShadowPipelineAccess;
import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.IntelHardware;
import dev.sodiumintel.AnvMakeUp;
import static dev.sodiumintel.DriverPlan.Feature.*;
import dev.sodiumintel.MakeUpLightWind;
import dev.sodiumintel.ShadowPassPolicy;
import dev.sodiumintel.WindPausePolicy;
import net.irisshaders.iris.backend.PipelineState;
import net.irisshaders.iris.pipeline.transform.PatchShaderType;
import net.irisshaders.iris.pipeline.transform.PatchedShader;
import net.irisshaders.iris.vulkan.VulkanGraphicsPipeline;
import net.irisshaders.iris.vulkan.VulkanSamplerHeap;
import net.irisshaders.iris.vulkan.VulkanShaderBindings;
import net.irisshaders.iris.vulkan.VulkanShaderCache;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkDevice;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.nio.ByteBuffer;
import java.util.BitSet;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.vulkan.VulkanGraphicsShader", remap = false)
abstract class IrisVulkanGraphicsShaderMixin {
    @Shadow @Final private PatchedShader shader;
    @Shadow @Final private VulkanShaderBindings bindings;
    @Shadow @Final private VulkanShaderCache cache;

    @Unique private static final BitSet SODIUMINTEL$EMPTY_ATTACHMENTS = new BitSet(0);
    @Unique private static final boolean SODIUMINTEL$LIGHT_WIND = !Boolean.getBoolean("sodiumintel.disableLightWind")
            && !Boolean.getBoolean("sodiumintel.disableCompatibleShaderOptimizations")
            && Boolean.parseBoolean(System.getProperty("sodiumintel.compatibleShaderOptimizations",
                    System.getProperty("sodiumintel.experimental.makeUpFps", "true")));
    @Unique private static final Set<MakeUpLightWind.Stage> SODIUMINTEL$LOGGED_FAST = ConcurrentHashMap.newKeySet();
    @Unique private static final Set<String> SODIUMINTEL$LOGGED_PREPASS = ConcurrentHashMap.newKeySet();
    @Unique private static final Set<String> SODIUMINTEL$LOGGED_STATIC_WIND = ConcurrentHashMap.newKeySet();

    @WrapOperation(
            method = {"lambda$compilePipeline$2", "lambda$compilePipeline$3"},
            at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/pipeline/transform/PatchedShader;writtenAttachments()Ljava/util/BitSet;"),
            require = 2)
    private BitSet sodiumIntel$depthOnlyShadowAttachments(PatchedShader patched, Operation<BitSet> original) {
        if (SODIUMINTEL$LIGHT_WIND && IntelHardware.allows(SHADOW_PASS)) {
            String frag = patched.sources().get(PatchShaderType.FRAGMENT);
            if (frag != null) {
                if (ShadowPassPolicy.allowDepthOnlyMakeUpShadow()) {
                    if (IntelHardware.anvShaders() && AnvMakeUp.isShadow(frag)) return SODIUMINTEL$EMPTY_ATTACHMENTS;
                    MakeUpLightWind.Stage stage = MakeUpLightWind.identify(frag);
                    if (stage == MakeUpLightWind.Stage.SHADOW_SOLID || stage == MakeUpLightWind.Stage.SHADOW_CUTOUT) {
                        return SODIUMINTEL$EMPTY_ATTACHMENTS;
                    }
                }
                if (ComplementaryPolicy.isEnabled() && ShadowPassPolicy.allowDepthOnlyComplementaryShadow()) {
                    ComplementaryPolicy.Stage compStage = ComplementaryPolicy.identify(frag);
                    if (compStage == ComplementaryPolicy.Stage.SHADOW_SOLID
                            || compStage == ComplementaryPolicy.Stage.SHADOW_CUTOUT) {
                        return SODIUMINTEL$EMPTY_ATTACHMENTS;
                    }
                }
            }
        }
        return original.call(patched);
    }

    @Inject(method = "lambda$compilePipeline$2", at = @At("RETURN"), require = 1)
    private void sodiumIntel$attachVariantsFromSpirv(
            VkDevice device,
            VulkanSamplerHeap heap,
            int[] colorFormats,
            PipelineState state,
            List<VulkanGraphicsPipeline.Attribute> attributes,
            VulkanGraphicsPipeline.WorldState worldState,
            boolean dynamicDepth,
            Map<PatchShaderType, ByteBuffer> spirv,
            CallbackInfoReturnable<VulkanGraphicsPipeline> cir) {
        this.sodiumIntel$attachVariants(cir.getReturnValue(), device, heap, colorFormats, state, attributes, worldState, dynamicDepth, spirv);
    }

    @Inject(method = "lambda$compilePipeline$3", at = @At("RETURN"), require = 1)
    private void sodiumIntel$attachVariantsFromLibrary(
            VkDevice device,
            VulkanSamplerHeap heap,
            int[] colorFormats,
            PipelineState state,
            List<VulkanGraphicsPipeline.Attribute> attributes,
            VulkanGraphicsPipeline.WorldState worldState,
            boolean dynamicDepth,
            VulkanGraphicsPipeline.ShaderLibrary library,
            CallbackInfoReturnable<VulkanGraphicsPipeline> cir) {
        this.sodiumIntel$attachVariants(cir.getReturnValue(), device, heap, colorFormats, state, attributes, worldState, dynamicDepth, null);
    }

    @Unique
    private void sodiumIntel$attachVariants(
            VulkanGraphicsPipeline primary,
            VkDevice device,
            VulkanSamplerHeap heap,
            int[] colorFormats,
            PipelineState state,
            List<VulkanGraphicsPipeline.Attribute> attributes,
            VulkanGraphicsPipeline.WorldState worldState,
            boolean dynamicDepth,
            Map<PatchShaderType, ByteBuffer> existingSpirv) {
        if (primary == null || !SODIUMINTEL$LIGHT_WIND
                || !IntelHardware.allows(MAKEUP_LIGHT_WIND)) {
            return;
        }
        String origFrag = this.shader.sources().get(PatchShaderType.FRAGMENT);
        String origVert = this.shader.sources().get(PatchShaderType.VERTEX);
        if (origFrag == null) return;
        boolean anv = IntelHardware.anvShaders();
        boolean customCutout = anv && AnvMakeUp.isCutout(origFrag);
        MakeUpLightWind.Stage stage = MakeUpLightWind.identify(origFrag);
        ComplementaryPolicy.Stage compStage = (stage == null) ? ComplementaryPolicy.identify(origFrag) : null;
        String staticVertSource = null;
        if (origVert != null && IntelHardware.allows(WIND_PAUSE) && WindPausePolicy.isEnabled()) {
            if (anv) staticVertSource = AnvMakeUp.staticWind(origVert);
            if (staticVertSource == null) staticVertSource = MakeUpLightWind.staticWindVert(origVert, true, true);
            if (staticVertSource == null) {
                staticVertSource = ComplementaryPolicy.staticWindVert(origVert, true, true);
            }
        }
        boolean isCompCutout = compStage == ComplementaryPolicy.Stage.TERRAIN_CUTOUT;
        boolean wantFastShadow = (stage == MakeUpLightWind.Stage.CUTOUT || stage == MakeUpLightWind.Stage.SOLID)
                && IntelHardware.allows(SHADOW_PASS) && ShadowPassPolicy.fastShadowVariantEnabled();
        boolean wantCutoutPrepass = (stage == MakeUpLightWind.Stage.CUTOUT || isCompCutout || customCutout)
                && IntelHardware.allows(CUTOUT_PREPASS) && CutoutPrepassPolicy.isEnabled()
                && worldState != null
                && !worldState.shadow()
                && worldState.depthFormat() != 0;
        boolean wantStaticWind = staticVertSource != null;
        if (!wantFastShadow && !wantCutoutPrepass && !wantStaticWind) return;

        String stageName = customCutout ? "ANV_CUTOUT" : isCompCutout
                ? "COMP_" + compStage.name()
                : (stage != null ? stage.name() : (compStage != null ? "COMP_" + compStage.name() : "WIND"));

        EnumMap<PatchShaderType, ByteBuffer> ownedBaseSpirv = null;
        ByteBuffer fastFragSpv = null;
        ByteBuffer prepassFragSpv = null;
        ByteBuffer prepassVertSpv = null;
        ByteBuffer equalFragSpv = null;
        ByteBuffer equalFastFragSpv = null;
        ByteBuffer staticVertSpv = null;
        ByteBuffer staticPrepassVertSpv = null;
        VulkanGraphicsPipeline prepassPipe = null;
        VulkanGraphicsPipeline equalPipe = null;
        VulkanGraphicsPipeline equalFastPipe = null;
        VulkanGraphicsPipeline staticPrimaryPipe = null;
        VulkanGraphicsPipeline staticFastPipe = null;
        VulkanGraphicsPipeline staticPrepassPipe = null;
        VulkanGraphicsPipeline staticEqualPipe = null;
        VulkanGraphicsPipeline staticEqualFastPipe = null;
        try {
            Map<PatchShaderType, ByteBuffer> baseSpirv = existingSpirv;
            if (baseSpirv == null) {
                ownedBaseSpirv = new EnumMap<>(PatchShaderType.class);
                for (var entry : this.shader.sources().entrySet()) {
                    ownedBaseSpirv.put(entry.getKey(),
                            this.cache.compile("si_base_" + stageName + "_" + entry.getKey().name(), entry.getKey(), entry.getValue()));
                }
                baseSpirv = ownedBaseSpirv;
            }

            if (wantStaticWind) {
                staticVertSpv = this.cache.compile("si_static_vert_" + stageName, PatchShaderType.VERTEX, staticVertSource);
                EnumMap<PatchShaderType, ByteBuffer> staticPrimaryMap = sodiumIntel$withVert(baseSpirv, staticVertSpv);
                staticPrimaryPipe = new VulkanGraphicsPipeline(
                        device, heap, staticPrimaryMap, colorFormats, state.vertexStride(), attributes,
                        state.blendModes(), this.shader.writtenAttachments(), worldState,
                        this.bindings.drawLayout(), dynamicDepth);
            }

            String fastFrag = null;
            if (wantFastShadow) {
                fastFrag = MakeUpLightWind.terrainNoTranslucentShadow(origFrag, true, true);
                if (fastFrag != null) {
                    fastFragSpv = this.cache.compile("si_fast_" + stageName, PatchShaderType.FRAGMENT, fastFrag);
                    VulkanGraphicsPipeline fast = new VulkanGraphicsPipeline(
                            device, heap, sodiumIntel$withFrag(baseSpirv, fastFragSpv), colorFormats, state.vertexStride(), attributes,
                            state.blendModes(), this.shader.writtenAttachments(), worldState,
                            this.bindings.drawLayout(), dynamicDepth);
                    ((FastShadowPipelineAccess) (Object) primary).sodiumIntel$setFastShadowVariant(fast);
                    if (staticVertSpv != null) {
                        staticFastPipe = new VulkanGraphicsPipeline(
                                device, heap, sodiumIntel$withVertAndFrag(baseSpirv, staticVertSpv, fastFragSpv),
                                colorFormats, state.vertexStride(), attributes,
                                state.blendModes(), this.shader.writtenAttachments(), worldState,
                                this.bindings.drawLayout(), dynamicDepth);
                    }
                    if (SODIUMINTEL$LOGGED_FAST.add(stage)) {
                        IntelCompanion.LOGGER.info("MakeUp 9.6b fast 4-tap no-translucent shadow pipeline prepared for {} (gpl={})",
                                stage, existingSpirv == null);
                    }
                }
            }

            if (wantCutoutPrepass) {
                String prepassFrag = customCutout ? AnvMakeUp.prepass(origFrag) : isCompCutout
                        ? ComplementaryPolicy.cutoutDepthPrepassFrag(origFrag, true, true)
                        : MakeUpLightWind.cutoutDepthPrepass(origFrag, true, true);
                if (prepassFrag != null) {
                    prepassFragSpv = this.cache.compile("si_prepass_" + stageName, PatchShaderType.FRAGMENT, prepassFrag);
                    EnumMap<PatchShaderType, ByteBuffer> prepassMap = sodiumIntel$withFrag(baseSpirv, prepassFragSpv);
                    if (origVert != null) {
                        String prepassVert = isCompCutout
                                ? ComplementaryPolicy.cutoutDepthPrepassVert(origVert, true, true)
                                : MakeUpLightWind.foliageDepthPrepass(origVert, true, true);
                        if (prepassVert != null) {
                            prepassVertSpv = this.cache.compile("si_prepass_vert_" + stageName, PatchShaderType.VERTEX, prepassVert);
                            prepassMap.put(PatchShaderType.VERTEX, prepassVertSpv.duplicate().rewind());
                        }
                    }
                    prepassPipe = new VulkanGraphicsPipeline(
                            device, heap, prepassMap, colorFormats, state.vertexStride(), attributes,
                            state.blendModes(), SODIUMINTEL$EMPTY_ATTACHMENTS, worldState,
                            this.bindings.drawLayout(), dynamicDepth);

                    if (staticVertSpv != null) {
                        EnumMap<PatchShaderType, ByteBuffer> staticPrepassMap = sodiumIntel$withFrag(baseSpirv, prepassFragSpv);
                        String staticPrepassVert = isCompCutout
                                ? ComplementaryPolicy.cutoutDepthPrepassVertStatic(origVert, true, true)
                                : MakeUpLightWind.foliageDepthPrepassStatic(origVert, true, true);
                        if (staticPrepassVert != null) {
                            staticPrepassVertSpv = this.cache.compile("si_static_prepass_vert_" + stageName, PatchShaderType.VERTEX, staticPrepassVert);
                            staticPrepassMap.put(PatchShaderType.VERTEX, staticPrepassVertSpv.duplicate().rewind());
                        } else {
                            staticPrepassMap.put(PatchShaderType.VERTEX, staticVertSpv.duplicate().rewind());
                        }
                        staticPrepassPipe = new VulkanGraphicsPipeline(
                                device, heap, staticPrepassMap, colorFormats, state.vertexStride(), attributes,
                                state.blendModes(), SODIUMINTEL$EMPTY_ATTACHMENTS, worldState,
                                this.bindings.drawLayout(), dynamicDepth);
                    }

                    String optOrigFrag = isCompCutout
                            ? ComplementaryPolicy.optimize(origFrag, true, true)
                            : MakeUpLightWind.optimize(origFrag, true, true, false);
                    String equalFrag = MakeUpLightWind.withEarlyFragmentTests(optOrigFrag);
                    equalFragSpv = this.cache.compile("si_eq_" + stageName, PatchShaderType.FRAGMENT, equalFrag);
                    if (fastFrag != null) {
                        String equalFastFrag = MakeUpLightWind.withEarlyFragmentTests(fastFrag);
                        equalFastFragSpv = this.cache.compile("si_eqfast_" + stageName, PatchShaderType.FRAGMENT, equalFastFrag);
                    }

                    CutoutPrepassPolicy.beginEqualDepthBuild();
                    try {
                        equalPipe = new VulkanGraphicsPipeline(
                                device, heap, sodiumIntel$withFrag(baseSpirv, equalFragSpv), colorFormats, state.vertexStride(), attributes,
                                state.blendModes(), this.shader.writtenAttachments(), worldState,
                                this.bindings.drawLayout(), dynamicDepth);
                        if (equalFastFragSpv != null) {
                            equalFastPipe = new VulkanGraphicsPipeline(
                                    device, heap, sodiumIntel$withFrag(baseSpirv, equalFastFragSpv), colorFormats, state.vertexStride(), attributes,
                                    state.blendModes(), this.shader.writtenAttachments(), worldState,
                                    this.bindings.drawLayout(), dynamicDepth);
                        }
                        if (staticVertSpv != null) {
                            staticEqualPipe = new VulkanGraphicsPipeline(
                                    device, heap, sodiumIntel$withVertAndFrag(baseSpirv, staticVertSpv, equalFragSpv),
                                    colorFormats, state.vertexStride(), attributes,
                                    state.blendModes(), this.shader.writtenAttachments(), worldState,
                                    this.bindings.drawLayout(), dynamicDepth);
                            if (equalFastFragSpv != null) {
                                staticEqualFastPipe = new VulkanGraphicsPipeline(
                                        device, heap, sodiumIntel$withVertAndFrag(baseSpirv, staticVertSpv, equalFastFragSpv),
                                        colorFormats, state.vertexStride(), attributes,
                                        state.blendModes(), this.shader.writtenAttachments(), worldState,
                                        this.bindings.drawLayout(), dynamicDepth);
                            }
                        }
                    } finally {
                        CutoutPrepassPolicy.endEqualDepthBuild();
                    }

                    ((FastShadowPipelineAccess) (Object) primary)
                            .sodiumIntel$setCutoutPrepassVariants(prepassPipe, equalPipe, equalFastPipe);
                    prepassPipe = null;
                    equalPipe = null;
                    equalFastPipe = null;
                    CutoutPrepassPolicy.markPackReady();
                    if (SODIUMINTEL$LOGGED_PREPASS.add(stageName)) {
                        IntelCompanion.LOGGER.info("{} CUTOUT alpha-test depth prepass + early_fragment_tests EQUAL shading prepared (gpl={})",
                                stageName, existingSpirv == null);
                    }
                }
            }

            if (staticPrimaryPipe != null) {
                ((FastShadowPipelineAccess) (Object) primary).sodiumIntel$setStaticWindVariants(
                        staticPrimaryPipe, staticFastPipe, staticPrepassPipe, staticEqualPipe, staticEqualFastPipe);
                staticPrimaryPipe = null;
                staticFastPipe = null;
                staticPrepassPipe = null;
                staticEqualPipe = null;
                staticEqualFastPipe = null;
                WindPausePolicy.markPackReady();
                if (SODIUMINTEL$LOGGED_STATIC_WIND.add(stageName)) {
                    IntelCompanion.LOGGER.info("WindPausePolicy STATIC dead-zone pipeline prepared for {} (radius={}, gpl={})",
                            stageName, WindPausePolicy.baseRadius(), existingSpirv == null);
                }
            }
        } catch (RuntimeException e) {
            if (prepassPipe != null) prepassPipe.close();
            if (equalPipe != null) equalPipe.close();
            if (equalFastPipe != null) equalFastPipe.close();
            if (staticPrimaryPipe != null) staticPrimaryPipe.close();
            if (staticFastPipe != null) staticFastPipe.close();
            if (staticPrepassPipe != null) staticPrepassPipe.close();
            if (staticEqualPipe != null) staticEqualPipe.close();
            if (staticEqualFastPipe != null) staticEqualFastPipe.close();
            IntelCompanion.LOGGER.warn("Could not compile specialized pipeline variant for {}: {}", stageName, e.toString());
        } finally {
            if (ownedBaseSpirv != null) {
                for (ByteBuffer buf : ownedBaseSpirv.values()) {
                    if (buf != null) MemoryUtil.memFree(buf);
                }
            }
            if (fastFragSpv != null) MemoryUtil.memFree(fastFragSpv);
            if (prepassFragSpv != null) MemoryUtil.memFree(prepassFragSpv);
            if (prepassVertSpv != null) MemoryUtil.memFree(prepassVertSpv);
            if (equalFragSpv != null) MemoryUtil.memFree(equalFragSpv);
            if (equalFastFragSpv != null) MemoryUtil.memFree(equalFastFragSpv);
            if (staticVertSpv != null) MemoryUtil.memFree(staticVertSpv);
            if (staticPrepassVertSpv != null) MemoryUtil.memFree(staticPrepassVertSpv);
        }
    }

    @Unique
    private static EnumMap<PatchShaderType, ByteBuffer> sodiumIntel$duplicateSpirv(Map<PatchShaderType, ByteBuffer> spirv) {
        EnumMap<PatchShaderType, ByteBuffer> map = new EnumMap<>(PatchShaderType.class);
        for (var entry : spirv.entrySet()) {
            map.put(entry.getKey(), entry.getValue().duplicate().rewind());
        }
        return map;
    }

    @Unique
    private static EnumMap<PatchShaderType, ByteBuffer> sodiumIntel$withFrag(
            Map<PatchShaderType, ByteBuffer> spirv, ByteBuffer fragSpv) {
        EnumMap<PatchShaderType, ByteBuffer> map = sodiumIntel$duplicateSpirv(spirv);
        map.put(PatchShaderType.FRAGMENT, fragSpv.duplicate().rewind());
        return map;
    }

    @Unique
    private static EnumMap<PatchShaderType, ByteBuffer> sodiumIntel$withVert(
            Map<PatchShaderType, ByteBuffer> spirv, ByteBuffer vertSpv) {
        EnumMap<PatchShaderType, ByteBuffer> map = sodiumIntel$duplicateSpirv(spirv);
        map.put(PatchShaderType.VERTEX, vertSpv.duplicate().rewind());
        return map;
    }

    @Unique
    private static EnumMap<PatchShaderType, ByteBuffer> sodiumIntel$withVertAndFrag(
            Map<PatchShaderType, ByteBuffer> spirv, ByteBuffer vertSpv, ByteBuffer fragSpv) {
        EnumMap<PatchShaderType, ByteBuffer> map = sodiumIntel$duplicateSpirv(spirv);
        map.put(PatchShaderType.VERTEX, vertSpv.duplicate().rewind());
        map.put(PatchShaderType.FRAGMENT, fragSpv.duplicate().rewind());
        return map;
    }
}
