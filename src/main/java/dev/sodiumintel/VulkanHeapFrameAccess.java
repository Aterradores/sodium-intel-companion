package dev.sodiumintel;

/**
 * Bridge into {@code VulkanSamplerHeap$Frame} for zero-allocation descriptor-equality fast checks.
 */
public interface VulkanHeapFrameAccess {
    void sodiumIntel$updateImageAndSampler(int imageIdx, long view, int samplerIdx, long sampler);

    long sodiumIntel$descriptorSet();
}
