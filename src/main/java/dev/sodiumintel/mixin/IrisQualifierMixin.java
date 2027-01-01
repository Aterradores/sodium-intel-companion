package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.sodiumintel.CpuAudit;
import dev.sodiumintel.IntelHardware;
import static dev.sodiumintel.DriverPlan.Feature.IRIS_VIEWS;
import io.github.douira.glsl_transformer.ast.node.type.qualifier.LayoutQualifier;
import io.github.douira.glsl_transformer.ast.node.type.qualifier.NamedLayoutQualifierPart;
import io.github.douira.glsl_transformer.ast.node.type.qualifier.StorageQualifier;
import io.github.douira.glsl_transformer.ast.node.type.qualifier.TypeQualifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

/** Two hot queries made by the Iris AST transformer while loading a pack.
 * Preserve list order and return the original node; never retain mutable ASTs. */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.pipeline.transform.Glsl", remap = false)
abstract class IrisQualifierMixin {
    @WrapMethod(method = "layout", require = 0)
    private static NamedLayoutQualifierPart sodiumIntel$layout(TypeQualifier qualifier, String name,
            Operation<NamedLayoutQualifierPart> original) {
        if (!IntelHardware.cachedIntelVulkan(IRIS_VIEWS)) return original.call(qualifier, name);
        NamedLayoutQualifierPart match = null;
        if (qualifier != null) {
            var parts = qualifier.getParts();
            search: for (int i = 0; i < parts.size(); i++) {
                if (!(parts.get(i) instanceof LayoutQualifier layout)) continue;
                var nested = layout.getParts();
                for (int j = 0; j < nested.size(); j++) {
                    if (nested.get(j) instanceof NamedLayoutQualifierPart p && p.getName().getName().equals(name)) {
                        match = p;
                        break search;
                    }
                }
            }
        }
        if (CpuAudit.ENABLED) {
            var expected = original.call(qualifier, name);
            CpuAudit.checkLayout(match == expected);
            return expected;
        }
        return match;
    }

    @WrapMethod(method = "hasStorage", require = 0)
    private static boolean sodiumIntel$storage(TypeQualifier qualifier, StorageQualifier.StorageType type,
            Operation<Boolean> original) {
        if (!IntelHardware.cachedIntelVulkan(IRIS_VIEWS)) return original.call(qualifier, type);
        boolean found = false;
        if (qualifier != null) {
            var parts = qualifier.getParts();
            for (int i = 0; i < parts.size(); i++) {
                if (parts.get(i) instanceof StorageQualifier storage && storage.storageType == type) {
                    found = true;
                    break;
                }
            }
        }
        if (CpuAudit.ENABLED) {
            boolean expected = original.call(qualifier, type);
            CpuAudit.checkStorage(found == expected);
            return expected;
        }
        return found;
    }
}
