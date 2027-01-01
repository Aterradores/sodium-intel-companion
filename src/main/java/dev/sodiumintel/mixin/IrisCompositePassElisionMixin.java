package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import dev.sodiumintel.CompositePassElisionPolicy;
import dev.sodiumintel.CompositePassElisionPolicy.Slot;
import dev.sodiumintel.IntelCompanion;
import it.unimi.dsi.fastutil.ints.Int2BooleanMap;
import net.irisshaders.iris.gl.framebuffer.ViewportData;
import net.irisshaders.iris.pipeline.CompositePass;
import net.irisshaders.iris.shaderpack.programs.ComputeSource;
import net.irisshaders.iris.shaderpack.programs.ProgramSource;
import net.irisshaders.iris.targets.CustomImage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import java.util.Set;

/**
 * Elides proven paired identity composite passes (e.g. MakeUp 9.6b {@code composite1} +
 * {@code composite2} when DoF, Bloom, TAA and Motion Blur are disabled) on Intel Vulkan.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.CompositeRenderer", remap = false)
abstract class IrisCompositePassElisionMixin {
    @Shadow @Final private CompositePass compositePass;
    @Shadow @Final private Set<CustomImage> customImages;

    @ModifyVariable(
            method = "<init>",
            at = @At(value = "INVOKE",
                    target = "Lit/unimi/dsi/fastutil/ints/Int2BooleanMap;forEach(Lit/unimi/dsi/fastutil/ints/IntBooleanBiConsumer;)V"),
            argsOnly = true,
            ordinal = 0,
            require = 0)
    private ProgramSource[] sodiumIntel$elideIdentityCompositePair(
            ProgramSource[] sources,
            @Local(argsOnly = true) ComputeSource[][] computes,
            @Local(argsOnly = true) Int2BooleanMap explicitFlips) {
        if (this.compositePass != CompositePass.COMPOSITE
                || sources == null || sources.length < 3
                || !IntelCompanion.compositePassElision()) {
            return sources;
        }
        Slot[] slots = new Slot[sources.length];
        for (int i = 0; i < sources.length; i++) {
            boolean hasCompute = sodiumIntel$hasCompute(computes, i);
            ProgramSource src = sources[i];
            if (src == null || !src.isValid()) {
                if (hasCompute) {
                    slots[i] = new Slot("compute-" + i, false, true, false, null, null,
                            null, false, false, false, false, true);
                }
                continue;
            }
            var directives = src.getDirectives();
            var explicit = directives.getExplicitFlips();
            int[] drawBuffers = directives.getDrawBuffers();
            boolean flipsColortex1 = sodiumIntel$contains(drawBuffers, 1) && explicit.getOrDefault(1, true);
            slots[i] = new Slot(
                    src.getName(),
                    true,
                    hasCompute,
                    src.getGeometrySource().isPresent()
                            || src.getTessControlSource().isPresent()
                            || src.getTessEvalSource().isPresent(),
                    src.getVertexSource().orElse(null),
                    src.getFragmentSource().orElse(null),
                    drawBuffers,
                    !directives.getMipmappedBuffers().isEmpty(),
                    directives.getBlendModeOverride().isPresent()
                            || !directives.getBufferBlendOverrides().isEmpty()
                            || directives.getAlphaTestOverride().isPresent(),
                    !explicit.isEmpty(),
                    flipsColortex1,
                    ViewportData.defaultValue().equals(directives.getViewportScale()));
        }

        int[] elide = CompositePassElisionPolicy.findElidablePair(
                slots,
                this.customImages != null && !this.customImages.isEmpty(),
                explicitFlips != null && !explicitFlips.isEmpty());
        if (elide.length == 0) {
            return sources;
        }

        ProgramSource[] filtered = sources.clone();
        StringBuilder names = new StringBuilder();
        for (int idx : elide) {
            if (names.length() > 0) names.append(" + ");
            names.append(filtered[idx].getName());
            filtered[idx] = null;
        }
        IntelCompanion.LOGGER.info(
                "Elided proven identity composite pass pair ({}) on Intel Vulkan (flip parity & output preserved)",
                names);
        return filtered;
    }

    @Unique
    private static boolean sodiumIntel$hasCompute(ComputeSource[][] computes, int index) {
        if (computes == null || index < 0 || index >= computes.length || computes[index] == null) {
            return false;
        }
        for (ComputeSource cs : computes[index]) {
            if (cs != null && cs.getSource().isPresent()) {
                return true;
            }
        }
        return false;
    }

    @Unique
    private static boolean sodiumIntel$contains(int[] values, int target) {
        if (values == null) return false;
        for (int v : values) {
            if (v == target) return true;
        }
        return false;
    }
}
