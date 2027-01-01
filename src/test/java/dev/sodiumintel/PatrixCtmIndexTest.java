package dev.sodiumintel;

import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class PatrixCtmIndexTest {
    private static final Identifier OAK = Identifier.parse("minecraft:block/oak_log");
    private static final Identifier OTHER = Identifier.parse("other:block/oak_log");
    private static final Identifier DIRT = Identifier.parse("minecraft:block/dirt");
    private static final PatrixCtmIndex.Metrics NONE = new PatrixCtmIndex.Metrics(0, 0, 0);

    private record Rule(int number, boolean eligible, Set<Identifier> tiles, int state, boolean multipass) {
        Set<Identifier> indexedTiles() { return eligible ? tiles : null; }
    }

    private record Slice(List<Rule> processors, List<Rule> multipass) {}

    // Mirrors the order and two independent output arrays in Continuity's computeSlice.
    private static Slice scan(Rule[] rules, int state, Identifier sprite) {
        var normal = new ArrayList<Rule>();
        var multi = new ArrayList<Rule>();
        for (Rule rule : rules) {
            if (rule.state != -1 && rule.state != state) continue;
            if (rule.tiles != null) {
                if (!rule.tiles.contains(sprite)) continue;
                if (rule.multipass) multi.add(rule);
            }
            normal.add(rule);
        }
        return new Slice(normal, multi);
    }

    @Test
    void keepsForeignRulesAndDuplicatePositionsEvenOnMisses() {
        var oak = new Rule(0, true, Set.of(OAK), -1, true);
        var foreign = new Rule(1, false, Set.of(DIRT), -1, true);
        var blockOnly = new Rule(2, true, null, 1, true);
        var both = new Rule(3, true, Set.of(OTHER, DIRT), 0, false);
        Rule[] rules = { oak, foreign, both, blockOnly, oak };
        var index = PatrixCtmIndex.reload(rules, Rule::indexedTiles, true, false);
        assertNotNull(index);
        assertEquals(3, index.indexedRules());
        assertEquals(3, index.spriteCount());
        Rule[] selected = index.candidates(rules, OAK);
        assertArrayEquals(new Rule[]{ oak, foreign, blockOnly, oak }, selected);
        assertSame(selected, index.candidates(rules, Identifier.parse("block/oak_log")));
        assertArrayEquals(new Rule[]{ foreign, both, blockOnly }, index.candidates(rules, OTHER));
        assertArrayEquals(new Rule[]{ foreign, blockOnly }, index.candidates(rules, Identifier.parse("block/air")));
        assertSame(rules, index.candidates(rules, null));
        assertEquals(NONE, PatrixCtmIndex.metrics());
    }

    @Test
    void matchesBothOrderedProcessorArraysForLargeMixedPack() {
        var random = new Random(2603);
        Identifier[] ids = IntStream.range(0, 1033).mapToObj(i -> Identifier.parse("block/tile_" + i))
                .toArray(Identifier[]::new);
        Rule[] rules = new Rule[1252];
        for (int i = 0; i < rules.length; i++) {
            Set<Identifier> match = new HashSet<>();
            match.add(ids[i % ids.length]);
            if (i % 13 == 0) match.add(ids[random.nextInt(ids.length)]);
            rules[i] = new Rule(i, i % 29 != 0, i % 47 == 0 ? null : match,
                    random.nextInt(4) - 1, random.nextBoolean());
        }
        var index = PatrixCtmIndex.reload(rules, Rule::indexedTiles, true, true);
        assertNotNull(index);
        long expectedCandidates = 0;
        for (Identifier id : ids) {
            for (int state = 0; state < 3; state++) {
                Rule[] candidates = index.candidates(rules, id);
                expectedCandidates += candidates.length;
                assertEquals(scan(rules, state, id), scan(candidates, state, id));
            }
        }
        long pairs = ids.length * 3L;
        var stats = PatrixCtmIndex.metrics();
        assertEquals(new PatrixCtmIndex.Metrics(pairs, pairs * rules.length, expectedCandidates), stats);
        assertTrue(stats.filteredRules() > stats.potentialRules() * 9 / 10);
    }

    @Test
    void oldWorkersCannotUseOrCountAnotherReload() {
        Rule[] first = { new Rule(1, true, Set.of(OAK), -1, true) };
        Rule[] second = first.clone();
        var old = PatrixCtmIndex.reload(first, Rule::indexedTiles, true, true);
        assertNotNull(old);
        assertSame(second, old.candidates(second, DIRT));
        assertEquals(NONE, PatrixCtmIndex.metrics());
        var current = PatrixCtmIndex.reload(second, Rule::indexedTiles, true, true);
        assertNotNull(current);
        assertSame(first, current.candidates(first, DIRT));
        IntStream.range(0, 2048).parallel().forEach(i -> {
            old.candidates(first, OAK);
            current.candidates(second, (i & 1) == 0 ? OAK : DIRT);
        });
        assertEquals(new PatrixCtmIndex.Metrics(2048, 2048, 1024), PatrixCtmIndex.metrics());
        assertNull(PatrixCtmIndex.reload(new Rule[0], Rule::indexedTiles, true, true));
        assertEquals(NONE, PatrixCtmIndex.metrics());
    }

    @Test
    void declinesDisabledForeignAndUnboundedMixedIndexes() {
        var foreign = new Rule(0, false, Set.of(OAK), -1, false);
        Rule[] rules = { foreign, new Rule(1, true, null, -1, false), new Rule(2, true, Set.of(), 0, false) };
        assertNull(PatrixCtmIndex.reload(rules, Rule::indexedTiles, true, true));
        assertNull(PatrixCtmIndex.reload(rules, ignored -> fail("Disabled index touched a rule"), false, true));

        Rule[] huge = new Rule[1026];
        Arrays.fill(huge, foreign);
        Set<Identifier> tiles = new HashSet<>();
        for (int i = 0; i < 1024; i++) tiles.add(Identifier.parse("block/tile_" + i));
        huge[0] = new Rule(1, true, tiles, -1, true);
        assertNull(PatrixCtmIndex.reload(huge, Rule::indexedTiles, true, true));
        assertEquals(NONE, PatrixCtmIndex.metrics());
    }
}
