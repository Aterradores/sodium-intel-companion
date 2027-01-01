package dev.sodiumintel.mixin;

import dev.sodiumintel.DrawUniformPlan;
import net.irisshaders.iris.pipeline.transform.ShaderResourceLayout;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.uniforms.buffer.UniformValues", remap = false)
abstract class IrisUniformLayoutMixin implements DrawUniformPlan {
    @Shadow private ShaderResourceLayout layout;
    @Shadow private java.nio.ByteBuffer data;

    @Override
    public java.nio.ByteBuffer sodiumIntel$auditData() {
        return data.slice(0, layout.uniformBufferSize());
    }

    @Unique private ShaderResourceLayout sodiumIntel$lastLayout;
    @Unique private int sodiumIntel$mask;

    @Override
    public int sodiumIntel$drawMask() {
        // Iris stores a Map.copyOf snapshot. resolveLayout can replace that snapshot.
        // Use the actual storage layout, not the set of registered names or the pack.
        var current = layout;
        if (current == null) return ALL;
        if (current != sodiumIntel$lastLayout) {
            sodiumIntel$mask = DrawUniformPlan.mask(current.uniforms());
            sodiumIntel$lastLayout = current;
        }
        return sodiumIntel$mask;
    }
}
