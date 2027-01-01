package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.sodiumintel.CpuAudit;
import dev.sodiumintel.IntelHardware;
import static dev.sodiumintel.DriverPlan.Feature.IRIS_VIEWS;
import dev.sodiumintel.PhaseNameTable;
import net.irisshaders.iris.pipeline.WorldRenderingPhase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import java.util.Locale;

/** Preserve debug groups, shadow prefixes and phase notifications, including identical transitions. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.IrisRenderingPipeline", remap = false)
abstract class IrisPhaseNameMixin {
    @Unique private PhaseNameTable sodiumIntel$labels;

    @WrapOperation(method = "setPhase", at = @At(value = "INVOKE",
            target = "Ljava/lang/String;toLowerCase(Ljava/util/Locale;)Ljava/lang/String;"), require = 0)
    private String sodiumIntel$lower(String name, Locale locale, Operation<String> original,
                                     @Local(argsOnly = true) WorldRenderingPhase phase) {
        if (locale != Locale.ROOT || !IntelHardware.cachedIntelVulkan(IRIS_VIEWS)) return original.call(name, locale);
        var table = sodiumIntel$labels;
        if (table == null) sodiumIntel$labels = table = new PhaseNameTable(WorldRenderingPhase.values().length);
        String hit = table.lower(phase.ordinal(), name);
        if (hit == null) return table.rememberLower(phase.ordinal(), name, original.call(name, locale));
        if (CpuAudit.ENABLED) CpuAudit.checkLabel(hit, original.call(name, locale));
        return hit;
    }

    @WrapOperation(method = "setPhase", at = @At(value = "INVOKE",
            target = "Lorg/apache/commons/lang3/StringUtils;capitalize(Ljava/lang/String;)Ljava/lang/String;"),
            require = 0)
    private String sodiumIntel$title(String text, Operation<String> original,
                                     @Local(argsOnly = true) WorldRenderingPhase phase) {
        var table = sodiumIntel$labels;
        if (table == null || !IntelHardware.cachedIntelVulkan(IRIS_VIEWS)) return original.call(text);
        String hit = table.title(phase.ordinal(), text);
        if (hit == null) return table.rememberTitle(phase.ordinal(), text, original.call(text));
        if (CpuAudit.ENABLED) CpuAudit.checkLabel(hit, original.call(text));
        return hit;
    }
}
