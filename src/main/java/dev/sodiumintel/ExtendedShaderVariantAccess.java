package dev.sodiumintel;

import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import net.irisshaders.iris.backend.GraphicsPipeline;
import net.irisshaders.iris.pipeline.transform.ShaderResourceLayout;
import net.irisshaders.iris.uniforms.buffer.DrawUniforms;

import java.util.List;
import java.util.Map;

/**
 * Bridge into {@code ExtendedShader$Variant} for 1-slot pipeline last-hit lookup and
 * precomputed UBO descriptor plan caching (invalidated automatically if {@code layout} changes).
 */
public interface ExtendedShaderVariantAccess {
    DrawUniforms sodiumIntel$uniforms();

    ShaderResourceLayout sodiumIntel$layout();

    GraphicsPipeline sodiumIntel$cachedPipeline(RenderPipeline source, List<VertexFormat> formats, GpuFormat depthFormat);

    void sodiumIntel$rememberPipeline(RenderPipeline source, List<VertexFormat> formats, GpuFormat depthFormat, GraphicsPipeline pipeline);

    Object sodiumIntel$getUboPlan(ShaderResourceLayout expectedLayout);

    void sodiumIntel$setUboPlan(ShaderResourceLayout layout, Object plan);

    Map<?, GraphicsPipeline> sodiumIntel$pipelines();
}
