package dev.sodiumintel;

import java.util.Arrays;

/**
 * Index of immutable Iris render-pass keys for a single VulkanRenderPassCache.
 * Only the owner knows whether a native render pass is still live. This index
 * holds attachment descriptions, never handles, framebuffers or texture views.
 */
public final class RenderPassKeys {
    static final int CAPACITY = 40;
    private final Entry[] entries = new Entry[CAPACITY];
    private int size;

    private record Entry(int[] formats, int depth, int[] loads, int depthLoad, int colorLayout, Object key) {}

    public static boolean eligible(int[] formats, int[] loads) {
        return formats != null && loads != null && formats.length == loads.length && formats.length <= 8;
    }

    private int indexOf(int[] formats, int depth, int[] loads, int depthLoad, int colorLayout) {
        for (int i = 0; i < size; i++) {
            Entry e = entries[i];
            if (e.depth == depth && e.depthLoad == depthLoad && e.colorLayout == colorLayout
                    && Arrays.equals(e.formats, formats) && Arrays.equals(e.loads, loads)) return i;
        }
        return -1;
    }

    // Most recently used first. Inserting into a full index drops only the tail.
    private void promote(int index, Entry entry) {
        if (index > 0) System.arraycopy(entries, 0, entries, 1, index);
        entries[0] = entry;
    }

    public Object find(int[] formats, int depth, int[] loads, int depthLoad, int colorLayout) {
        int index = indexOf(formats, depth, loads, depthLoad, colorLayout);
        if (index < 0) return null;
        Entry hit = entries[index];
        if (index > 0) promote(index, hit);
        return hit.key;
    }

    public void remember(int[] formats, int depth, int[] loads, int depthLoad, int colorLayout, Object key) {
        if (key == null || !eligible(formats, loads)) return;
        int index = indexOf(formats, depth, loads, depthLoad, colorLayout);
        // Callers reuse both arrays immediately after a draw.
        Entry entry = new Entry(formats.clone(), depth, loads.clone(), depthLoad, colorLayout, key);
        if (index < 0) {
            if (size < CAPACITY) size++;
            index = size - 1;
        }
        promote(index, entry);
    }
}
