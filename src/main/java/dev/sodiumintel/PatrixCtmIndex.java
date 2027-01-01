package dev.sodiumintel;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.resources.Identifier;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Function;

/** A per-reload shortlist for Continuity's cold (block state, sprite) cache misses. */
public final class PatrixCtmIndex<T> {
    /** Carry provenance on the original predicate without retaining the pack or resource manager. */
    public interface Source {
        void sodiumIntel$markEligible();
        Set<Identifier> sodiumIntel$eligibleTiles();
    }

    // Unrelated rules must appear in every bucket. Bound that expansion on large mixed packs.
    private static final int MAX_REFERENCES = 1 << 20;
    private static final int MAX_SPRITES = 1 << 16;

    private final T[] original;
    private final T[] common;
    private final Map<Identifier, T[]> bySprite;
    private final Counters trace;
    private static volatile Counters currentTrace;

    public static boolean active() { return PatrixSpriteLookup.active(); }

    private PatrixCtmIndex(T[] original, T[] common, Map<Identifier, T[]> bySprite, boolean tracing) {
        this.original = original;
        this.common = common;
        this.bySprite = bySprite;
        this.trace = tracing ? new Counters(original.length) : null;
    }

    /** Null leaves the entire scan with Continuity. Only publish fully constructed arrays. */
    public static <T> PatrixCtmIndex<T> reload(T[] rules, Function<T, Set<Identifier>> tiles,
                                                boolean enabled, boolean tracing) {
        PatrixCtmIndex<T> index = enabled ? build(rules, tiles, tracing) : null;
        currentTrace = index == null ? null : index.trace;
        PatrixSpriteLookup.reload(index != null);
        return index;
    }

    private static <T> PatrixCtmIndex<T> build(T[] rules, Function<T, Set<Identifier>> tiles, boolean tracing) {
        if (rules.length > MAX_REFERENCES) return null;
        var common = new IntArrayList();
        var positions = new HashMap<Identifier, IntArrayList>();
        int links = 0;
        for (int i = 0; i < rules.length; i++) {
            Set<Identifier> ids = tiles.apply(rules[i]);
            if (ids == null || ids.isEmpty()) {
                common.add(i);
                continue;
            }
            if (ids.size() > MAX_REFERENCES - links) return null;
            links += ids.size();
            for (Identifier id : ids) {
                if (id == null) return null;
                positions.computeIfAbsent(id, ignored -> new IntArrayList(1)).add(i);
                if (positions.size() > MAX_SPRITES) return null;
            }
        }
        if (positions.isEmpty() || links + (positions.size() + 1L) * common.size() > MAX_REFERENCES) {
            return null;
        }

        Map<Identifier, T[]> buckets = HashMap.newHashMap(positions.size());
        positions.forEach((id, selected) -> buckets.put(id, merge(rules, common, selected)));
        return new PatrixCtmIndex<>(rules, merge(rules, common, new IntArrayList()), buckets, tracing);
    }

    /** Both lists are in original pack priority order. Preserve duplicate occurrences too. */
    private static <T> T[] merge(T[] rules, IntArrayList common, IntArrayList selected) {
        T[] result = Arrays.copyOf(rules, common.size() + selected.size());
        int a = 0, b = 0;
        for (int i = 0; i < result.length; i++) {
            boolean takeCommon = b == selected.size()
                    || (a < common.size() && common.getInt(a) < selected.getInt(b));
            result[i] = rules[takeCommon ? common.getInt(a++) : selected.getInt(b++)];
        }
        return result;
    }

    /** The caller iterates the returned array read-only, exactly like Continuity's own array. */
    public T[] candidates(T[] actual, Identifier sprite) {
        // A worker can observe either side of reload. Never combine different generations.
        if (actual != original || sprite == null) return actual;
        T[] result = bySprite.getOrDefault(sprite, common);
        if (trace != null) {
            trace.pairs.increment();
            trace.candidates.add(result.length);
        }
        return result;
    }

    public int indexedRules() { return original.length - common.length; }
    public int spriteCount() { return bySprite.size(); }

    private static final class Counters {
        final int totalRules;
        final LongAdder pairs = new LongAdder();
        final LongAdder candidates = new LongAdder();

        Counters(int totalRules) { this.totalRules = totalRules; }
    }

    public record Metrics(long pairs, long potentialRules, long candidateRules) {
        public long filteredRules() { return potentialRules - candidateRules; }
    }

    public static Metrics metrics() {
        Counters trace = currentTrace;
        if (trace == null) return new Metrics(0, 0, 0);
        long candidates = trace.candidates.sum();
        long pairs = trace.pairs.sum();
        return new Metrics(pairs, pairs * trace.totalRules, candidates);
    }
}
