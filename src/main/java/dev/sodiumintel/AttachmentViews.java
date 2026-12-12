package dev.sodiumintel;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;

/** One immutable snapshot per call, in draw-buffer order. Never cache GPU views. */
public final class AttachmentViews {
    private AttachmentViews() {}

    public static <V> List<V> snapshot(int[] buffers, Int2ObjectMap<Supplier<V>> attachments) {
        // Stream.toList permits nulls, including a supplier returning null.
        if (buffers.length == 1) return Collections.singletonList(resolve(attachments, buffers[0]));
        var result = new ArrayList<V>(buffers.length);
        for (int buffer : buffers) result.add(resolve(attachments, buffer));
        return Collections.unmodifiableList(result);
    }

    private static <V> V resolve(Int2ObjectMap<Supplier<V>> attachments, int buffer) {
        var supplier = attachments.get(buffer);
        if (supplier == null) throw new NullPointerException("missing attachment " + buffer);
        return supplier.get();
    }
}
