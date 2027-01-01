package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.sodiumintel.CutoutPrepassPolicy;
import dev.sodiumintel.FastShadowPipelineAccess;
import dev.sodiumintel.ShadowPassPolicy;
import dev.sodiumintel.WindPausePolicy;
import net.irisshaders.iris.vulkan.VulkanGraphicsPipeline;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkPipelineDepthStencilStateCreateInfo;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "net.irisshaders.iris.vulkan.VulkanGraphicsPipeline", remap = false)
abstract class IrisVulkanGraphicsPipelineMixin implements FastShadowPipelineAccess {
    @Shadow private long pipeline;
    @Shadow private long pipelineLayout;
    @Unique private VulkanGraphicsPipeline sodiumIntel$fastShadowVariant;
    @Unique private VulkanGraphicsPipeline sodiumIntel$cutoutPrepassVariant;
    @Unique private VulkanGraphicsPipeline sodiumIntel$equalShadeVariant;
    @Unique private VulkanGraphicsPipeline sodiumIntel$equalShadeFastVariant;
    @Unique private VulkanGraphicsPipeline sodiumIntel$staticPrimaryVariant;
    @Unique private VulkanGraphicsPipeline sodiumIntel$staticFastShadowVariant;
    @Unique private VulkanGraphicsPipeline sodiumIntel$staticCutoutPrepassVariant;
    @Unique private VulkanGraphicsPipeline sodiumIntel$staticEqualShadeVariant;
    @Unique private VulkanGraphicsPipeline sodiumIntel$staticEqualShadeFastVariant;

    @Override
    public long sodiumIntel$rawPipeline() {
        return this.pipeline;
    }

    @Override
    public long sodiumIntel$rawLayout() {
        return this.pipelineLayout;
    }

    @Override
    public void sodiumIntel$setFastShadowVariant(Object variant) {
        if (variant instanceof VulkanGraphicsPipeline p) {
            this.sodiumIntel$fastShadowVariant = p;
        }
    }

    @Override
    public void sodiumIntel$setCutoutPrepassVariants(Object prepass, Object equalShade, Object equalShadeFastShadow) {
        if (prepass instanceof VulkanGraphicsPipeline p) {
            this.sodiumIntel$cutoutPrepassVariant = p;
        }
        if (equalShade instanceof VulkanGraphicsPipeline p) {
            this.sodiumIntel$equalShadeVariant = p;
        }
        if (equalShadeFastShadow instanceof VulkanGraphicsPipeline p) {
            this.sodiumIntel$equalShadeFastVariant = p;
        }
    }

    @Override
    public void sodiumIntel$setStaticWindVariants(
            Object staticPrimary,
            Object staticFastShadow,
            Object staticCutoutPrepass,
            Object staticEqualShade,
            Object staticEqualShadeFastShadow) {
        if (staticPrimary instanceof VulkanGraphicsPipeline p) {
            this.sodiumIntel$staticPrimaryVariant = p;
        }
        if (staticFastShadow instanceof VulkanGraphicsPipeline p) {
            this.sodiumIntel$staticFastShadowVariant = p;
        }
        if (staticCutoutPrepass instanceof VulkanGraphicsPipeline p) {
            this.sodiumIntel$staticCutoutPrepassVariant = p;
        }
        if (staticEqualShade instanceof VulkanGraphicsPipeline p) {
            this.sodiumIntel$staticEqualShadeVariant = p;
        }
        if (staticEqualShadeFastShadow instanceof VulkanGraphicsPipeline p) {
            this.sodiumIntel$staticEqualShadeFastVariant = p;
        }
    }

    @Unique private static final boolean SODIUMINTEL$TRACE = Boolean.getBoolean("sodiumintel.anv_trace");
    @Unique private boolean sodiumIntel$reportedWind;
    @Unique private boolean sodiumIntel$reportedDepth;

    @Unique
    private VulkanGraphicsPipeline sodiumIntel$activeVariant() {
        boolean staticWind = WindPausePolicy.isStaticZoneActive();
        if (CutoutPrepassPolicy.isPrepassActive()) {
            if (staticWind && this.sodiumIntel$staticCutoutPrepassVariant != null) {
                return this.sodiumIntel$staticCutoutPrepassVariant;
            }
            return this.sodiumIntel$cutoutPrepassVariant;
        }
        if (CutoutPrepassPolicy.isEqualShadeActive()) {
            if (ShadowPassPolicy.shadowTex0Equals1()) {
                if (staticWind && this.sodiumIntel$staticEqualShadeFastVariant != null) {
                    return this.sodiumIntel$staticEqualShadeFastVariant;
                }
                if (this.sodiumIntel$equalShadeFastVariant != null) {
                    return this.sodiumIntel$equalShadeFastVariant;
                }
            }
            if (staticWind && this.sodiumIntel$staticEqualShadeVariant != null) {
                return this.sodiumIntel$staticEqualShadeVariant;
            }
            if (this.sodiumIntel$equalShadeVariant != null) {
                return this.sodiumIntel$equalShadeVariant;
            }
        }
        if (ShadowPassPolicy.shadowTex0Equals1()) {
            if (staticWind && this.sodiumIntel$staticFastShadowVariant != null) {
                return this.sodiumIntel$staticFastShadowVariant;
            }
            if (this.sodiumIntel$fastShadowVariant != null) {
                return this.sodiumIntel$fastShadowVariant;
            }
        }
        if (staticWind && this.sodiumIntel$staticPrimaryVariant != null) {
            return this.sodiumIntel$staticPrimaryVariant;
        }
        return null;
    }

    @Inject(method = "depthStencil", at = @At("RETURN"), require = 1)
    private static void sodiumIntel$overrideEqualDepthStencil(
            MemoryStack stack,
            VulkanGraphicsPipeline.WorldState worldState,
            int depthMode,
            CallbackInfoReturnable<VkPipelineDepthStencilStateCreateInfo> cir) {
        if (CutoutPrepassPolicy.isBuildingEqualDepth()) {
            VkPipelineDepthStencilStateCreateInfo info = cir.getReturnValue();
            if (info != null) {
                info.depthTestEnable(true)
                        .depthWriteEnable(false)
                        .depthCompareOp(VK10.VK_COMPARE_OP_EQUAL);
            }
        }
    }

    @WrapOperation(
            method = "bind",
            at = @At(value = "FIELD",
                    target = "Lnet/irisshaders/iris/vulkan/VulkanGraphicsPipeline;pipeline:J",
                    opcode = Opcodes.GETFIELD),
            require = 0)
    private long sodiumIntel$selectFastShadowPipeline(VulkanGraphicsPipeline self, Operation<Long> original) {
        VulkanGraphicsPipeline variant = this.sodiumIntel$activeVariant();
        if (variant != null) {
            long handle = ((FastShadowPipelineAccess) (Object) variant).sodiumIntel$rawPipeline();
            if (handle != 0L) {
                if (SODIUMINTEL$TRACE && !sodiumIntel$reportedWind && WindPausePolicy.isStaticZoneActive()) {
                    sodiumIntel$reportedWind = true;
                    dev.sodiumintel.IntelCompanion.LOGGER.info("ANV WindPause STATIC bound");
                }
                if (SODIUMINTEL$TRACE && !sodiumIntel$reportedDepth && CutoutPrepassPolicy.isEqualShadeActive()) {
                    sodiumIntel$reportedDepth = true;
                    dev.sodiumintel.IntelCompanion.LOGGER.info("ANV CUTOUT EQUAL bound");
                }
                return handle;
            }
        }
        return original.call(self);
    }

    @WrapOperation(
            method = {"layout", "pushConstants", "pushUniforms"},
            at = @At(value = "FIELD",
                    target = "Lnet/irisshaders/iris/vulkan/VulkanGraphicsPipeline;pipelineLayout:J",
                    opcode = Opcodes.GETFIELD),
            require = 0)
    private long sodiumIntel$selectFastShadowLayout(VulkanGraphicsPipeline self, Operation<Long> original) {
        VulkanGraphicsPipeline variant = this.sodiumIntel$activeVariant();
        if (variant != null) {
            long handle = ((FastShadowPipelineAccess) (Object) variant).sodiumIntel$rawLayout();
            if (handle != 0L) return handle;
        }
        return original.call(self);
    }

    @Inject(method = "close", at = @At("TAIL"), require = 0)
    private void sodiumIntel$closeFastShadowVariant(CallbackInfo ci) {
        this.sodiumIntel$fastShadowVariant = sodiumIntel$closeVariant(this.sodiumIntel$fastShadowVariant);
        this.sodiumIntel$cutoutPrepassVariant = sodiumIntel$closeVariant(this.sodiumIntel$cutoutPrepassVariant);
        this.sodiumIntel$equalShadeVariant = sodiumIntel$closeVariant(this.sodiumIntel$equalShadeVariant);
        this.sodiumIntel$equalShadeFastVariant = sodiumIntel$closeVariant(this.sodiumIntel$equalShadeFastVariant);
        this.sodiumIntel$staticPrimaryVariant = sodiumIntel$closeVariant(this.sodiumIntel$staticPrimaryVariant);
        this.sodiumIntel$staticFastShadowVariant = sodiumIntel$closeVariant(this.sodiumIntel$staticFastShadowVariant);
        this.sodiumIntel$staticCutoutPrepassVariant = sodiumIntel$closeVariant(this.sodiumIntel$staticCutoutPrepassVariant);
        this.sodiumIntel$staticEqualShadeVariant = sodiumIntel$closeVariant(this.sodiumIntel$staticEqualShadeVariant);
        this.sodiumIntel$staticEqualShadeFastVariant = sodiumIntel$closeVariant(this.sodiumIntel$staticEqualShadeFastVariant);
    }

    @Unique
    private static VulkanGraphicsPipeline sodiumIntel$closeVariant(VulkanGraphicsPipeline variant) {
        if (variant != null) {
            variant.close();
        }
        return null;
    }
}
