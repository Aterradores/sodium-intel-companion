package dev.sodiumintel;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Pure, deterministic precomputation and descriptor-shadow helpers for universal Iris
 * {@code VulkanShaderBindings} 2.0 and {@code ExtendedShader.apply} dispatch.
 */
public final class VulkanBindingPlanPolicy {
    private VulkanBindingPlanPolicy() {}

    /**
     * Deduplicates bindings by slot in iteration order (matching {@code LinkedHashMap.computeIfAbsent}),
     * keeping only the first binding registered for each slot.
     */
    public static <S, B> Map<S, B> deduplicateFirstWins(Iterable<B> bindings, Function<B, S> slotOf) {
        LinkedHashMap<S, B> map = new LinkedHashMap<>();
        for (B binding : bindings) {
            S slot = slotOf.apply(binding);
            if (slot != null) {
                map.putIfAbsent(slot, binding);
            }
        }
        return map;
    }

    /**
     * Partitions deduplicated slot bindings into heap-resident entries (those not marked as draw slots)
     * in their exact original iteration order.
     */
    public static <S, B> List<Map.Entry<S, B>> selectHeapEntries(Map<S, B> deduplicated, Predicate<S> isDraw) {
        ArrayList<Map.Entry<S, B>> out = new ArrayList<>();
        for (Map.Entry<S, B> entry : deduplicated.entrySet()) {
            if (!isDraw.test(entry.getKey())) {
                out.add(entry);
            }
        }
        return out;
    }

    /**
     * Computes the Vulkan {@code dstArrayElement} for each ordered draw slot, resetting to 0 whenever
     * the slot's descriptor type changes (matching {@code VulkanShaderBindings.bind}).
     */
    public static <T> int[] computeArrayElements(List<T> slotTypes) {
        int n = slotTypes.size();
        int[] elements = new int[n];
        int arrayElement = 0;
        T currentType = null;
        for (int i = 0; i < n; i++) {
            T type = slotTypes.get(i);
            if (type != currentType) {
                currentType = type;
                arrayElement = 0;
            }
            elements[i] = arrayElement++;
        }
        return elements;
    }

    /**
     * Strips the {@code iris_} prefix from a shader UBO descriptor name to obtain the draw-resource lookup key,
     * matching {@code ExtendedShader.apply}.
     */
    public static String uboResourceKey(String descriptorName) {
        return descriptorName.startsWith("iris_") ? descriptorName.substring(5) : descriptorName;
    }

    /**
     * Primitive flat mirror of a {@code VulkanSamplerHeap.Frame}'s flushed {@code written} image views
     * (binding=1, type=2, layout=1, buffer=null) and samplers (binding=0, type=0, buffer=null).
     *
     * <p>A value of {@code 0L} is a fail-closed sentinel meaning "unknown or non-standard layout",
     * forcing fallback to the exact original {@code writeImage}/{@code writeSampler} path.
     */
    public static final class DescriptorShadowTable {
        private static final int INITIAL_IMAGES = 32;
        private static final int INITIAL_SAMPLERS = 16;
        private long[] writtenImages = new long[INITIAL_IMAGES];
        private long[] writtenSamplers = new long[INITIAL_SAMPLERS];

        public void recordFlushed(int binding, int index, int type, long view, long sampler, int layout, boolean hasBuffer) {
            if (index < 0) return;
            if (binding == 1) {
                if (index >= this.writtenImages.length) {
                    this.writtenImages = Arrays.copyOf(this.writtenImages, Math.max(index + 1, Math.min(index + 32, this.writtenImages.length << 1)));
                }
                this.writtenImages[index] = (!hasBuffer && type == 2 && layout == 1 && sampler == 0L && view != 0L) ? view : 0L;
            } else if (binding == 0) {
                if (index >= this.writtenSamplers.length) {
                    this.writtenSamplers = Arrays.copyOf(this.writtenSamplers, Math.max(index + 1, Math.min(index + 16, this.writtenSamplers.length << 1)));
                }
                this.writtenSamplers[index] = (!hasBuffer && type == 0 && view == 0L && layout == 0 && sampler != 0L) ? sampler : 0L;
            }
        }

        public boolean matchesFlushedImage(int imageIdx, long view) {
            return view != 0L && imageIdx >= 0 && imageIdx < this.writtenImages.length && this.writtenImages[imageIdx] == view;
        }

        public boolean matchesFlushedSampler(int samplerIdx, long sampler) {
            return sampler != 0L && samplerIdx >= 0 && samplerIdx < this.writtenSamplers.length && this.writtenSamplers[samplerIdx] == sampler;
        }

        public void clear() {
            Arrays.fill(this.writtenImages, 0L);
            Arrays.fill(this.writtenSamplers, 0L);
        }

        int imageCapacityForTest() {
            return this.writtenImages.length;
        }

        int samplerCapacityForTest() {
            return this.writtenSamplers.length;
        }
    }

    /**
     * Render-thread confined 1-element list reused only across a synchronous {@code bindPipeline} call
     * and cleared immediately in {@code finally}.
     */
    public static final class ReusableSingletonList<T> extends AbstractList<T> implements RandomAccess {
        private T value;

        public void setValue(T value) {
            this.value = value;
        }

        public void clearValue() {
            this.value = null;
        }

        @Override
        public T get(int index) {
            if (index != 0) throw new IndexOutOfBoundsException(index);
            return this.value;
        }

        @Override
        public int size() {
            return 1;
        }
    }
}
