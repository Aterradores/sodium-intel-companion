package dev.sodiumintel.mixin;

import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.backend.vulkan.VulkanRenderPass;
import dev.sodiumintel.UniformBindingDiagnostics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.nio.IntBuffer;

@Mixin(VulkanRenderPass.class)
abstract class VulkanRenderPassMixin {
    @Inject(method = "setUniform", at = @At("HEAD"))
    private void sodiumIntel$diagnoseBinding(int binding, Object value, CallbackInfo callback) {
        if (UniformBindingDiagnostics.ENABLED) UniformBindingDiagnostics.noteBinding(false);
    }

    @Inject(method = "draw", at = @At("HEAD"))
    private void sodiumIntel$diagnoseDraw(int count, int instances, int firstVertex, int firstInstance, CallbackInfo callback) {
        if (UniformBindingDiagnostics.ENABLED) UniformBindingDiagnostics.noteDraw(count, instances);
    }

    @Inject(method = "drawIndexed", at = @At("HEAD"))
    private void sodiumIntel$diagnoseIndexedDraw(int count, int instances, int firstIndex, int vertexOffset,
                                               int firstInstance, CallbackInfo callback) {
        if (UniformBindingDiagnostics.ENABLED) UniformBindingDiagnostics.noteDraw(count, instances);
    }

    @Inject(method = "multiDraw(Ljava/nio/IntBuffer;III)V", at = @At("HEAD"))
    private void sodiumIntel$diagnoseMultiDraw(IntBuffer commands, int instances, int firstInstance, int count,
                                             CallbackInfo callback) {
        if (UniformBindingDiagnostics.ENABLED) UniformBindingDiagnostics.noteDraw(count, instances);
    }

    @Inject(method = "multiDrawIndexed(Ljava/nio/IntBuffer;III)V", at = @At("HEAD"))
    private void sodiumIntel$diagnoseMultiIndexedDraw(IntBuffer commands, int instances, int firstInstance, int count,
                                                    CallbackInfo callback) {
        if (UniformBindingDiagnostics.ENABLED) UniformBindingDiagnostics.noteDraw(count, instances);
    }

    @Inject(method = "drawIndirect", at = @At("HEAD"))
    private void sodiumIntel$diagnoseIndirectDraw(GpuBufferSlice commands, int count, CallbackInfo callback) {
        if (UniformBindingDiagnostics.ENABLED) UniformBindingDiagnostics.noteDraw(count, 1);
    }

    @Inject(method = "drawIndexedIndirect", at = @At("HEAD"))
    private void sodiumIntel$diagnoseIndexedIndirectDraw(GpuBufferSlice commands, int count, CallbackInfo callback) {
        if (UniformBindingDiagnostics.ENABLED) UniformBindingDiagnostics.noteDraw(count, 1);
    }
}
