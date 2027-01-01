package dev.sodiumintel.mixin;

import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuBuffer;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuSampler;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTextureView;
import dev.sodiumintel.IntelHardware;
import static dev.sodiumintel.DriverPlan.Feature.BINDING_PLAN;
import dev.sodiumintel.VulkanBindingPlanPolicy;
import dev.sodiumintel.VulkanHeapFrameAccess;
import net.irisshaders.iris.gl.sampler.SamplerHolder;
import net.irisshaders.iris.pipeline.transform.ShaderResourceLayout;
import net.irisshaders.iris.samplers.PackSamplers;
import net.irisshaders.iris.samplers.ProgramSamplers;
import net.irisshaders.iris.samplers.SamplerBindingPlan;
import net.irisshaders.iris.samplers.SamplerHeapLayout;
import net.irisshaders.iris.uniforms.buffer.DrawUniforms;
import net.irisshaders.iris.vulkan.VulkanPackResources;
import net.irisshaders.iris.vulkan.VulkanSamplerHeap;
import net.irisshaders.iris.vulkan.VulkanShaderBindings;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.KHRPushDescriptor;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
import org.lwjgl.vulkan.VkDescriptorImageInfo;
import org.lwjgl.vulkan.VkWriteDescriptorSet;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Universal Iris {@code VulkanShaderBindings.bind} 2.0 hot-path specialization.
 *
 * <p>Precomputes the immutable slot/descriptor topology once per {@code (VulkanShaderBindings, VulkanSamplerHeap)}
 * pair, resolves the current {@code VulkanSamplerHeap.Frame} once per draw (instead of once per sampler),
 * evaluates every texture/image/buffer supplier afresh on every draw call (zero cached handles), uses
 * {@link VulkanHeapFrameAccess} to skip redundant {@code ImageSampler}/{@code DescriptorWrite} allocations
 * when descriptors are already flushed in the active frame's descriptor set, and shares a single
 * {@link MemoryStack} across set-0 binding and set-1 push descriptors.
 */
@Pseudo
@Mixin(targets = "net.irisshaders.iris.vulkan.VulkanShaderBindings", remap = false)
abstract class IrisVulkanShaderBindingsMixin {
    @Shadow @Final private ProgramSamplers resources;
    @Shadow @Final private VulkanPackResources pack;
    @Shadow @Final private List<SamplerHeapLayout.Slot> drawSlots;
    @Shadow @Final private List<ShaderResourceLayout.Descriptor> drawResources;

    @Unique private VulkanSamplerHeap sodiumIntel$compiledHeap;
    @Unique private HeapEntry[] sodiumIntel$heapPlan;
    @Unique private DrawSlotEntry[] sodiumIntel$drawSlotPlan;
    @Unique private DrawResourceEntry[] sodiumIntel$drawResourcePlan;
    @Unique private int sodiumIntel$totalWrites;
    @Unique private int sodiumIntel$imageInfoCount;
    @Unique private boolean sodiumIntel$planFailed;

    @Inject(method = "bind", at = @At("HEAD"), cancellable = true, require = 0)
    private void sodiumIntel$bindFast(VkCommandBuffer cmd, long pipelineLayout, int bindPoint, DrawUniforms uniforms, CallbackInfo ci) {
        if (this.sodiumIntel$planFailed || !IntelHardware.cachedIntelVulkan(BINDING_PLAN)) return;
        VulkanSamplerHeap heap = this.pack.getSamplerHeap();
        if (heap == null) return;
        if (this.sodiumIntel$compiledHeap != heap) {
            if (!this.sodiumIntel$buildPlan(heap)) {
                this.sodiumIntel$planFailed = true;
                return;
            }
        }

        // 1. Resolve current frame ONCE per draw and evaluate every heap-resident sampler afresh.
        VulkanSamplerHeap.Frame frame = heap.frame();
        VulkanHeapFrameAccess fastFrame = (frame instanceof VulkanHeapFrameAccess access) ? access : null;
        HeapEntry[] heapPlan = this.sodiumIntel$heapPlan;
        for (int i = 0; i < heapPlan.length; i++) {
            HeapEntry e = heapPlan[i];
            SamplerHolder.TextureBinding.Resolved resolved = e.binding.texture().resolve(e.refType);
            long view = resolved.image() == null
                    ? ((VulkanGpuTextureView) resolved.texture()).vkImageView()
                    : resolved.image().getView();
            long sampler = resolved.nativeSampler() == null
                    ? heap.sampler(resolved.sampler())
                    : ((VulkanGpuSampler) resolved.nativeSampler()).vkSampler();
            if (fastFrame != null) {
                fastFrame.sodiumIntel$updateImageAndSampler(e.imageIdx, view, e.samplerIdx, sampler);
            } else {
                heap.update(e.indices, new VulkanSamplerHeap.ImageSampler(view, sampler, 1));
            }
        }

        int totalWrites = this.sodiumIntel$totalWrites;
        boolean directHeapBind = fastFrame != null && (heap instanceof IrisVulkanSamplerHeapAccess);

        if (totalWrites == 0) {
            if (directHeapBind) {
                frame.flushDescriptors();
                IrisVulkanSamplerHeapAccess heapAccess = (IrisVulkanSamplerHeapAccess) heap;
                long setLayout = bindPoint == 0 ? heapAccess.sodiumIntel$graphicsLayout() : heapAccess.sodiumIntel$computeLayout();
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    VK10.vkCmdBindDescriptorSets(cmd, bindPoint, setLayout, 0, stack.longs(fastFrame.sodiumIntel$descriptorSet()), null);
                }
            } else {
                heap.bind(cmd, bindPoint);
            }
            ci.cancel();
            return;
        }

        // 2 & 3. Flush descriptors, bind set-0 heap, and push set-1 descriptors in a single MemoryStack scope.
        if (directHeapBind) {
            frame.flushDescriptors();
        } else {
            heap.bind(cmd, bindPoint);
        }

        DrawSlotEntry[] drawPlan = this.sodiumIntel$drawSlotPlan;
        DrawResourceEntry[] resPlan = this.sodiumIntel$drawResourcePlan;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (directHeapBind) {
                IrisVulkanSamplerHeapAccess heapAccess = (IrisVulkanSamplerHeapAccess) heap;
                long setLayout = bindPoint == 0 ? heapAccess.sodiumIntel$graphicsLayout() : heapAccess.sodiumIntel$computeLayout();
                VK10.vkCmdBindDescriptorSets(cmd, bindPoint, setLayout, 0, stack.longs(fastFrame.sodiumIntel$descriptorSet()), null);
            }

            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(totalWrites, stack);
            VkDescriptorImageInfo.Buffer allImages = this.sodiumIntel$imageInfoCount > 0
                    ? VkDescriptorImageInfo.calloc(this.sodiumIntel$imageInfoCount, stack) : null;
            int imgCursor = 0;

            for (int i = 0; i < drawPlan.length; i++) {
                DrawSlotEntry d = drawPlan[i];
                VkWriteDescriptorSet w = writes.get(i)
                        .sType$Default()
                        .dstBinding(d.dstBinding)
                        .dstArrayElement(d.dstArrayElement)
                        .descriptorCount(1);
                if (d.texelBuffer) {
                    w.descriptorType(VK10.VK_DESCRIPTOR_TYPE_UNIFORM_TEXEL_BUFFER)
                            .pTexelBufferView(stack.longs(d.binding.texelBuffer().getAsLong()));
                } else {
                    SamplerHolder.TextureBinding.Resolved resolved = d.binding.texture().resolve(d.refType);
                    long view = resolved.image() == null
                            ? ((VulkanGpuTextureView) resolved.texture()).vkImageView()
                            : resolved.image().getView();
                    long sampler = resolved.nativeSampler() == null
                            ? heap.sampler(resolved.sampler())
                            : ((VulkanGpuSampler) resolved.nativeSampler()).vkSampler();
                    VkDescriptorImageInfo.Buffer slice = allImages.slice(imgCursor++, 1);
                    slice.get(0).imageView(view).sampler(sampler).imageLayout(1);
                    w.descriptorType(VK10.VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER).pImageInfo(slice);
                }
            }

            Map<String, List<GpuBufferSlice>> uniformBuffers = null;
            int baseIdx = drawPlan.length;
            for (int i = 0; i < resPlan.length; i++) {
                DrawResourceEntry r = resPlan[i];
                VkWriteDescriptorSet w = writes.get(baseIdx + i)
                        .sType$Default()
                        .dstBinding(r.dstBinding)
                        .descriptorType(r.descriptorType);
                if (r.isImage) {
                    ProgramSamplers.ImageBinding img = r.imageBinding;
                    long view = img.image() == null
                            ? ((VulkanGpuTextureView) img.texture().get()).vkImageView()
                            : img.image().get().getView();
                    VkDescriptorImageInfo.Buffer slice = allImages.slice(imgCursor++, 1);
                    slice.get(0).imageView(view).imageLayout(1);
                    w.descriptorCount(1).pImageInfo(slice);
                } else {
                    if (uniformBuffers == null) {
                        uniformBuffers = uniforms.uniformBuffers();
                    }
                    List<GpuBufferSlice> slices = uniformBuffers.get(r.uniformName);
                    int count = slices.size();
                    VkDescriptorBufferInfo.Buffer bufInfos = VkDescriptorBufferInfo.calloc(count, stack);
                    for (int j = 0; j < count; j++) {
                        GpuBufferSlice s = slices.get(j);
                        bufInfos.get(j)
                                .buffer(((VulkanGpuBuffer) s.buffer()).vkBuffer())
                                .offset(s.offset())
                                .range(s.length());
                    }
                    w.descriptorCount(count).pBufferInfo(bufInfos);
                }
            }

            KHRPushDescriptor.vkCmdPushDescriptorSetKHR(cmd, bindPoint, pipelineLayout, 1, writes);
        }
        ci.cancel();
    }

    @Unique
    private boolean sodiumIntel$buildPlan(VulkanSamplerHeap heap) {
        if (!(this.pack instanceof IrisVulkanPackResourcesAccess access)) return false;
        PackSamplers packSamplers = access.sodiumIntel$pack();
        Map<SamplerHeapLayout.Slot, SamplerBindingPlan.DescriptorIndices> descriptors = access.sodiumIntel$descriptors();
        SamplerHeapLayout layout = this.pack.getLayout();
        if (packSamplers == null || descriptors == null || layout == null) return false;

        Map<SamplerHeapLayout.Slot, ProgramSamplers.SamplerBinding> dedup = VulkanBindingPlanPolicy.deduplicateFirstWins(
                this.resources.getSamplers().values(),
                b -> packSamplers.getSlot(b.reference()));

        List<Map.Entry<SamplerHeapLayout.Slot, ProgramSamplers.SamplerBinding>> heapEntries =
                VulkanBindingPlanPolicy.selectHeapEntries(dedup, layout::isDraw);
        HeapEntry[] heapPlan = new HeapEntry[heapEntries.size()];
        for (int i = 0; i < heapEntries.size(); i++) {
            var e = heapEntries.get(i);
            ProgramSamplers.SamplerBinding b = e.getValue();
            SamplerBindingPlan.DescriptorIndices idx = descriptors.get(e.getKey());
            if (b == null || b.texture() == null || idx == null) return false;
            heapPlan[i] = new HeapEntry(b, b.reference().type(), idx, idx.image(), idx.sampler());
        }

        int drawSlotCount = this.drawSlots.size();
        List<SamplerHeapLayout.Type> slotTypes = new ArrayList<>(drawSlotCount);
        for (int i = 0; i < drawSlotCount; i++) {
            slotTypes.add(this.drawSlots.get(i).type());
        }
        int[] arrayElements = VulkanBindingPlanPolicy.computeArrayElements(slotTypes);
        DrawSlotEntry[] drawPlan = new DrawSlotEntry[drawSlotCount];
        int imgInfos = 0;
        for (int i = 0; i < drawSlotCount; i++) {
            SamplerHeapLayout.Slot slot = this.drawSlots.get(i);
            ProgramSamplers.SamplerBinding b = dedup.get(slot);
            if (b == null) return false;
            boolean texel = b.texture() == null;
            if (!texel) imgInfos++;
            drawPlan[i] = new DrawSlotEntry(b, b.reference().type(), slot.type().binding(), arrayElements[i], texel);
        }

        int drawResCount = this.drawResources.size();
        DrawResourceEntry[] resPlan = new DrawResourceEntry[drawResCount];
        Map<String, ProgramSamplers.ImageBinding> images = this.resources.getImages();
        for (int i = 0; i < drawResCount; i++) {
            ShaderResourceLayout.Descriptor desc = this.drawResources.get(i);
            boolean isImage = desc.kind() == ShaderResourceLayout.Kind.IMAGE;
            ProgramSamplers.ImageBinding imgBinding = null;
            if (isImage) {
                imgBinding = images.get(desc.name());
                if (imgBinding == null) return false;
                imgInfos++;
            }
            resPlan[i] = new DrawResourceEntry(
                    desc.binding(), VulkanShaderBindings.descriptorType(desc), isImage, imgBinding, desc.name());
        }

        this.sodiumIntel$heapPlan = heapPlan;
        this.sodiumIntel$drawSlotPlan = drawPlan;
        this.sodiumIntel$drawResourcePlan = resPlan;
        this.sodiumIntel$totalWrites = drawSlotCount + drawResCount;
        this.sodiumIntel$imageInfoCount = imgInfos;
        this.sodiumIntel$compiledHeap = heap;
        return true;
    }

    @Unique
    private record HeapEntry(
            ProgramSamplers.SamplerBinding binding,
            SamplerHeapLayout.Type refType,
            SamplerBindingPlan.DescriptorIndices indices,
            int imageIdx,
            int samplerIdx) {}

    @Unique
    private record DrawSlotEntry(
            ProgramSamplers.SamplerBinding binding,
            SamplerHeapLayout.Type refType,
            int dstBinding,
            int dstArrayElement,
            boolean texelBuffer) {}

    @Unique
    private record DrawResourceEntry(
            int dstBinding,
            int descriptorType,
            boolean isImage,
            ProgramSamplers.ImageBinding imageBinding,
            String uniformName) {}
}
