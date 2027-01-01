package dev.sodiumintel;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;

import java.util.AbstractList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/** One immutable snapshot per call, in draw-buffer order. Never cache GPU views. */
public final class AttachmentViews {
    private AttachmentViews() {}

    private static final List<?> EMPTY = java.util.stream.Stream.empty().toList();

    // Fixed pair avoids both ArrayList's backing array and a second unmodifiableList wrapper.
    // List.of would reject nulls and even contains(null), both legal on the original Stream.toList snapshot.
    private static final class Pair<V> extends Frozen<V> {
        private final V first, second;
        Pair(V first, V second) { this.first = first; this.second = second; }
        @Override public int size() { return 2; }
        @Override public V get(int i) {
            Objects.checkIndex(i, 2);
            return i == 0 ? first : second;
        }
        @Override public boolean contains(Object o) {
            return Objects.equals(o, first) || Objects.equals(o, second);
        }
        @Override public int indexOf(Object o) {
            if (Objects.equals(o, first)) return 0;
            return Objects.equals(o, second) ? 1 : -1;
        }
        @Override public int lastIndexOf(Object o) {
            if (Objects.equals(o, second)) return 1;
            return Objects.equals(o, first) ? 0 : -1;
        }
    }

    private abstract static class Frozen<V> extends AbstractList<V> implements RandomAccess {
        @Override public boolean remove(Object value) { throw new UnsupportedOperationException(); }
        @Override public boolean addAll(Collection<? extends V> values) { throw new UnsupportedOperationException(); }
        @Override public boolean addAll(int index, Collection<? extends V> values) { throw new UnsupportedOperationException(); }
        @Override public void clear() { throw new UnsupportedOperationException(); }
        @Override protected void removeRange(int fromIndex, int toIndex) { throw new UnsupportedOperationException(); }
        @Override public boolean removeIf(Predicate<? super V> filter) { throw new UnsupportedOperationException(); }
        @Override public boolean removeAll(Collection<?> c) { throw new UnsupportedOperationException(); }
        @Override public boolean retainAll(Collection<?> c) { throw new UnsupportedOperationException(); }
        @Override public void replaceAll(UnaryOperator<V> operator) { throw new UnsupportedOperationException(); }
        @Override public void sort(Comparator<? super V> c) { throw new UnsupportedOperationException(); }
    }

    // Fresh, private storage. Suppliers may return null or change across consecutive passes.
    private static final class Snapshot<V> extends Frozen<V> {
        private final Object[] values;
        Snapshot(int[] buffers, Int2ObjectMap<Supplier<V>> attachments) {
            values = new Object[buffers.length];
            for (int i = 0; i < buffers.length; i++) values[i] = resolve(attachments, buffers[i]);
        }
        @Override public int size() { return values.length; }
        @SuppressWarnings("unchecked")
        @Override public V get(int index) { return (V) values[Objects.checkIndex(index, values.length)]; }
    }

    @SuppressWarnings("unchecked")
    public static <V> List<V> snapshot(int[] buffers, Int2ObjectMap<Supplier<V>> attachments) {
        // Stream.toList permits nulls, including a supplier returning null.
        if (buffers.length == 0) return (List<V>) EMPTY;
        if (buffers.length == 1) return Collections.singletonList(resolve(attachments, buffers[0]));
        if (buffers.length == 2) return new Pair<>(resolve(attachments, buffers[0]), resolve(attachments, buffers[1]));
        return new Snapshot<>(buffers, attachments);
    }

    private static <V> V resolve(Int2ObjectMap<Supplier<V>> attachments, int buffer) {
        var supplier = attachments.get(buffer);
        if (supplier == null) throw new NullPointerException("missing attachment " + buffer);
        return supplier.get();
    }
}
