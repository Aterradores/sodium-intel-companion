package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import dev.sodiumintel.ExtendedShaderVariantAccess;
import dev.sodiumintel.IntelHardware;
import static dev.sodiumintel.DriverPlan.Feature.EXTENDED_SHADER;
import dev.sodiumintel.VulkanBindingPlanPolicy;
import net.irisshaders.iris.backend.GraphicsPipeline;
import net.irisshaders.iris.backend.IrisRenderPass;
import net.irisshaders.iris.gl.blending.AlphaTest;
import net.irisshaders.iris.gl.blending.BlendMode;
import net.irisshaders.iris.pipeline.IrisRenderPipeline;
import net.irisshaders.iris.pipeline.transform.ShaderResourceLayout;
import net.irisshaders.iris.targets.WorldRenderTargets;
import net.irisshaders.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.uniforms.CommonUniforms;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Universal Iris {@code ExtendedShader.apply} fast path.
 *
 * <p>Eliminates per-draw {@code PipelineKey}, 6-argument capturing lambda, {@code LinkedHashMap},
 * {@code String.substring(5)}, and {@code List.of(slice)} allocations on steady-state world draws
 * while preserving exact validation, exception behavior, push constants, and {@code finally} cleanup.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.programs.ExtendedShader", remap = false)
abstract class IrisExtendedShaderMixin {
    @Shadow @Final private String name;
    @Shadow @Final private AlphaTest alpha;
    @Shadow @Final private Map<WorldRenderTargets.Phase, ?> variants;
    @Shadow private Map<String, Object> drawResources;
    @Shadow private Map<String, List<GpuBufferSlice>> uniformBuffers;
    @Shadow private boolean closed;

    @Invoker("blend")
    abstract BlendMode sodiumIntel$invokeBlend(RenderPipeline source);

    @Inject(method = "apply", at = @At("HEAD"), cancellable = true, require = 0)
    private void sodiumIntel$applyFast(
            IrisRenderPass pass,
            IrisRenderPipeline irisPipeline,
            WorldRenderTargets.Phase phase,
            GpuFormat depthFormat,
            Map<String, Object> resources,
            ByteBuffer pushConstants,
            long vertexCount,
            long instanceCount,
            CallbackInfo ci) {
        if (this.closed || !IntelHardware.cachedIntelVulkan(EXTENDED_SHADER)) return;
        Object rawVariant = this.variants.get(phase);
        if (!(rawVariant instanceof ExtendedShaderVariantAccess variant)) return;
        RenderPipeline source = irisPipeline.source();
        List<VertexFormat> formats = irisPipeline.vertexFormats();
        GraphicsPipeline graphicsPipeline = variant.sodiumIntel$cachedPipeline(source, formats, depthFormat);
        if (graphicsPipeline == null) return;

        ShaderResourceLayout layout = variant.sodiumIntel$layout();
        if (layout == null) return;
        UboPlan plan = (UboPlan) variant.sodiumIntel$getUboPlan(layout);
        if (plan == null) {
            plan = sodiumIntel$buildUboPlan(layout);
            variant.sodiumIntel$setUboPlan(layout, plan);
        }

        this.drawResources = resources;
        boolean usedScratch = false;
        try {
            CapturedRenderingState.INSTANCE.setCurrentAlphaTest(this.alpha.reference());
            CapturedRenderingState.INSTANCE.setBlendMode(this.sodiumIntel$invokeBlend(source));
            CommonUniforms.writeDrawUniforms(variant.sodiumIntel$uniforms());

            if (plan.requiresPushConstants && pushConstants == null) {
                throw new IllegalStateException("Shader " + this.name + " requires Sodium push constants");
            }

            UboEntry[] entries = plan.entries;
            if (entries.length == 0) {
                this.uniformBuffers = Map.of();
            } else if (!plan.inUse) {
                plan.inUse = true;
                usedScratch = true;
                for (int i = 0; i < entries.length; i++) {
                    UboEntry e = entries[i];
                    Object val = resources.get(e.resourceKey);
                    if (!(val instanceof GpuBufferSlice slice)) {
                        throw new IllegalStateException("Missing uniform buffer " + e.resourceKey + " for shader " + this.name);
                    }
                    e.holder.setValue(slice);
                }
                this.uniformBuffers = plan.reusableMap;
            } else {
                // Defensive re-entrancy fallback
                HashMap<String, List<GpuBufferSlice>> map = new HashMap<>(entries.length * 2);
                for (int i = 0; i < entries.length; i++) {
                    UboEntry e = entries[i];
                    Object val = resources.get(e.resourceKey);
                    if (!(val instanceof GpuBufferSlice slice)) {
                        throw new IllegalStateException("Missing uniform buffer " + e.resourceKey + " for shader " + this.name);
                    }
                    map.put(e.descriptorName, List.of(slice));
                }
                this.uniformBuffers = map;
            }

            pass.bindPipeline(graphicsPipeline);
            if (pushConstants != null) {
                pass.pushConstants(pushConstants);
            }
        } finally {
            if (usedScratch) {
                for (UboEntry e : plan.entries) {
                    e.holder.clearValue();
                }
                plan.inUse = false;
            }
            this.drawResources = Map.of();
            this.uniformBuffers = Map.of();
        }
        ci.cancel();
    }

    @WrapOperation(
            method = "apply",
            at = @At(value = "INVOKE", target = "Lnet/irisshaders/iris/backend/IrisRenderPass;bindPipeline(Lnet/irisshaders/iris/backend/GraphicsPipeline;)V"),
            require = 0)
    private void sodiumIntel$capturePipelineOnMiss(
            IrisRenderPass pass,
            GraphicsPipeline graphicsPipeline,
            Operation<Void> original,
            IrisRenderPass argPass,
            IrisRenderPipeline irisPipeline,
            WorldRenderTargets.Phase phase,
            GpuFormat depthFormat,
            Map<String, Object> resources,
            ByteBuffer pushConstants,
            long vertexCount,
            long instanceCount) {
        if (graphicsPipeline != null && this.variants.get(phase) instanceof ExtendedShaderVariantAccess variant) {
            variant.sodiumIntel$rememberPipeline(irisPipeline.source(), irisPipeline.vertexFormats(), depthFormat, graphicsPipeline);
        }
        original.call(pass, graphicsPipeline);
    }

    @Unique
    private static UboPlan sodiumIntel$buildUboPlan(ShaderResourceLayout layout) {
        boolean needsPush = false;
        List<UboEntry> list = new ArrayList<>();
        for (ShaderResourceLayout.Descriptor desc : layout.descriptors()) {
            if (desc.kind() != ShaderResourceLayout.Kind.UNIFORM_BUFFER) continue;
            String descName = desc.name();
            if ("iris_FrameUniforms".equals(descName)) continue;
            if ("iris_SodiumPushConstants".equals(descName)) {
                needsPush = true;
                continue;
            }
            String key = VulkanBindingPlanPolicy.uboResourceKey(descName);
            list.add(new UboEntry(descName, key, new VulkanBindingPlanPolicy.ReusableSingletonList<>()));
        }
        UboEntry[] entries = list.toArray(new UboEntry[0]);
        HashMap<String, List<GpuBufferSlice>> map = entries.length == 0 ? null : new HashMap<>(entries.length * 2);
        if (map != null) {
            for (UboEntry e : entries) {
                map.put(e.descriptorName, e.holder);
            }
        }
        return new UboPlan(needsPush, entries, map);
    }

    @Unique
    private static final class UboEntry {
        final String descriptorName;
        final String resourceKey;
        final VulkanBindingPlanPolicy.ReusableSingletonList<GpuBufferSlice> holder;

        UboEntry(String descriptorName, String resourceKey, VulkanBindingPlanPolicy.ReusableSingletonList<GpuBufferSlice> holder) {
            this.descriptorName = descriptorName;
            this.resourceKey = resourceKey;
            this.holder = holder;
        }
    }

    @Unique
    private static final class UboPlan {
        final boolean requiresPushConstants;
        final UboEntry[] entries;
        final Map<String, List<GpuBufferSlice>> reusableMap;
        boolean inUse;

        UboPlan(boolean requiresPushConstants, UboEntry[] entries, Map<String, List<GpuBufferSlice>> reusableMap) {
            this.requiresPushConstants = requiresPushConstants;
            this.entries = entries;
            this.reusableMap = reusableMap;
        }
    }
}
