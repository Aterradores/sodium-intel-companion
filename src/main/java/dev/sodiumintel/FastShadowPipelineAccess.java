package dev.sodiumintel;

/**
 * Bridge into {@code VulkanGraphicsPipeline} for selecting precompiled fast-shadow and
 * CUTOUT depth-prepass / {@code EQUAL}-depth shading pipeline variants while keeping
 * {@code VkPipeline} and {@code VkPipelineLayout} handles strictly synchronized.
 */
public interface FastShadowPipelineAccess {
    long sodiumIntel$rawPipeline();

    long sodiumIntel$rawLayout();

    void sodiumIntel$setFastShadowVariant(Object variant);

    void sodiumIntel$setCutoutPrepassVariants(Object prepass, Object equalShade, Object equalShadeFastShadow);

    void sodiumIntel$setStaticWindVariants(
            Object staticPrimary,
            Object staticFastShadow,
            Object staticCutoutPrepass,
            Object staticEqualShade,
            Object staticEqualShadeFastShadow);
}
