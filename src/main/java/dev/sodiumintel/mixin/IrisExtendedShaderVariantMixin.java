package dev.sodiumintel.mixin;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import dev.sodiumintel.ExtendedShaderVariantAccess;
import net.irisshaders.iris.backend.GraphicsPipeline;
import net.irisshaders.iris.pipeline.transform.ShaderResourceLayout;
import net.irisshaders.iris.uniforms.buffer.DrawUniforms;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import java.util.List;
import java.util.Map;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.programs.ExtendedShader$Variant", remap = false)
abstract class IrisExtendedShaderVariantMixin implements ExtendedShaderVariantAccess {
    @Shadow @Final private DrawUniforms uniforms;
    @Shadow @Final private Map<?, GraphicsPipeline> pipelines;
    @Shadow private ShaderResourceLayout layout;

    @Unique private RenderPipeline sodiumIntel$lastSource;
    @Unique private List<VertexFormat> sodiumIntel$lastFormats;
    @Unique private GpuFormat sodiumIntel$lastDepthFormat;
    @Unique private GraphicsPipeline sodiumIntel$lastPipeline;
    @Unique private ShaderResourceLayout sodiumIntel$uboPlanLayout;
    @Unique private Object sodiumIntel$uboPlan;

    @Override
    public DrawUniforms sodiumIntel$uniforms() {
        return this.uniforms;
    }

    @Override
    public ShaderResourceLayout sodiumIntel$layout() {
        return this.layout;
    }

    @Override
    public GraphicsPipeline sodiumIntel$cachedPipeline(RenderPipeline source, List<VertexFormat> formats, GpuFormat depthFormat) {
        if (this.sodiumIntel$lastPipeline != null
                && this.sodiumIntel$lastSource == source
                && this.sodiumIntel$lastFormats == formats
                && this.sodiumIntel$lastDepthFormat == depthFormat) {
            return this.sodiumIntel$lastPipeline;
        }
        return null;
    }

    @Override
    public void sodiumIntel$rememberPipeline(RenderPipeline source, List<VertexFormat> formats, GpuFormat depthFormat, GraphicsPipeline pipeline) {
        this.sodiumIntel$lastSource = source;
        this.sodiumIntel$lastFormats = formats;
        this.sodiumIntel$lastDepthFormat = depthFormat;
        this.sodiumIntel$lastPipeline = pipeline;
    }

    @Override
    public Object sodiumIntel$getUboPlan(ShaderResourceLayout expectedLayout) {
        return this.sodiumIntel$uboPlanLayout == expectedLayout ? this.sodiumIntel$uboPlan : null;
    }

    @Override
    public void sodiumIntel$setUboPlan(ShaderResourceLayout layout, Object plan) {
        this.sodiumIntel$uboPlanLayout = layout;
        this.sodiumIntel$uboPlan = plan;
    }

    @Override
    public Map<?, GraphicsPipeline> sodiumIntel$pipelines() {
        return this.pipelines;
    }
}
