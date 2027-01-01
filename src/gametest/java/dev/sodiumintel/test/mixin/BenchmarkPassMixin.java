package dev.sodiumintel.test.mixin;

import com.mojang.renderpearl.api.commands.RenderPassDescriptor;
import com.mojang.renderpearl.backend.api.RenderPassBackend;
import com.mojang.renderpearl.backend.vulkan.VulkanCommandEncoder;
import dev.sodiumintel.GpuCapture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Sample one quarter of the render passes in a profiled GameTest, rotating the phase per submission. */
@Mixin(value = VulkanCommandEncoder.class, remap = false)
abstract class BenchmarkPassMixin {
    @Unique private static final boolean BENCHMARK$PASSES = Boolean.getBoolean("sodiumintel.anv_passes");
    @Unique private String benchmark$sample;
    @Unique private long benchmark$marker;
    @Unique private int benchmark$index, benchmark$phase;

    @Inject(method = "createRenderPass", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/vulkan/KHRDynamicRendering;vkCmdBeginRenderingKHR(Lorg/lwjgl/vulkan/VkCommandBuffer;Lorg/lwjgl/vulkan/VkRenderingInfo;)V"))
    private void benchmark$begin(RenderPassDescriptor desc, CallbackInfoReturnable<RenderPassBackend> ci) {
        if (!BENCHMARK$PASSES || !GpuCapture.active() || ((benchmark$index++ & 3) != benchmark$phase)) return;
        String name = desc.label() == null ? "unknown" : desc.label().get();
        benchmark$sample = "pass_" + name.replace(',', '_').replace('\n', '_').replace('\r', '_');
        benchmark$marker = GpuCapture.openScope(benchmark$sample);
    }

    @Inject(method = "submitRenderPass", at = @At("RETURN"))
    private void benchmark$finish(CallbackInfo ci) {
        if (!BENCHMARK$PASSES || benchmark$marker == 0) return;
        GpuCapture.closeScope(benchmark$sample, benchmark$marker);
        benchmark$marker = 0;
    }

    @Inject(method = "submit", at = @At("RETURN"))
    private void benchmark$next(CallbackInfo ci) {
        if (!BENCHMARK$PASSES) return;
        benchmark$phase = (benchmark$phase + 1) & 3;
        benchmark$index = 0;
    }
}
