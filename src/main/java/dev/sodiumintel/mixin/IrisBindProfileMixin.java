package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.sodiumintel.FrameCapture;
import dev.sodiumintel.IrisFrameProfiler.Kind;
import net.irisshaders.iris.uniforms.buffer.DrawUniforms;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.vulkan.VulkanShaderBindings", remap = false)
abstract class IrisBindProfileMixin {
    @WrapMethod(method = "bind(Lorg/lwjgl/vulkan/VkCommandBuffer;JILnet/irisshaders/iris/uniforms/buffer/DrawUniforms;)V",
            remap = false, require = 1)
    private void sodiumIntel$profileBind(VkCommandBuffer commands, long layout, int stage, DrawUniforms uniforms,
                                           Operation<Void> original) {
        var window = FrameCapture.irisFrame();
        if (window == null || !window.enter(Kind.BIND)) {
            original.call(commands, layout, stage, uniforms);
            return;
        }
        long start = System.nanoTime();
        boolean success = false;
        try {
            original.call(commands, layout, stage, uniforms);
            success = true;
        } finally {
            window.exit(Kind.BIND, System.nanoTime() - start, success);
        }
    }
}
