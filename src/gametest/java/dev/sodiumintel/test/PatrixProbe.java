package dev.sodiumintel.test;

import me.pepperbell.continuity.api.client.QuadProcessor;
import me.pepperbell.continuity.client.model.QuadProcessors;
import me.pepperbell.continuity.client.model.QuadProcessors.ProcessorHolder;
import me.pepperbell.continuity.client.model.QuadProcessors.Slice;
import me.pepperbell.continuity.client.processor.BaseCachingPredicates;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.Blocks;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Set;
import java.util.TreeSet;

/** After the FPS window, test the real, uncached Continuity method on the live atlas. */
final class PatrixProbe {
    private static volatile int checksum;

    private PatrixProbe() {}

    private static Object field(Object instance, Class<?> owner, String name) throws ReflectiveOperationException {
        var f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(instance);
    }

    static void run(Minecraft mc, Path dir) {
        try {
            var method = QuadProcessors.class.getDeclaredMethod("computeSlice", BlockState.class, TextureAtlasSprite.class);
            method.setAccessible(true);
            MethodHandle compute = MethodHandles.lookup().unreflect(method);
            var rules = (ProcessorHolder[]) field(null, QuadProcessors.class, "processorHolders");
            var names = new TreeSet<Identifier>(Comparator.comparing(Identifier::toString));
            for (var rule : rules) {
                if (rule.predicates() instanceof BaseCachingPredicates base) {
                    Object tiles = field(base, BaseCachingPredicates.class, "spriteIdSet");
                    if (tiles instanceof Set<?> ids) for (Object id : ids) names.add((Identifier) id);
                }
            }
            var sprites = new ArrayList<TextureAtlasSprite>();
            mc.getAtlasManager().forEach((name, atlas) -> {
                if (name.equals(TextureAtlas.LOCATION_BLOCKS) || name.equals(Identifier.withDefaultNamespace("blocks"))) {
                    for (var id : names) {
                        var sprite = atlas.getSprite(id);
                        if (sprite != null && sprite.contents().name().equals(id)) sprites.add(sprite);
                    }
                    sprites.add(atlas.missingSprite());
                }
            });
            if (sprites.size() < 100) throw new AssertionError("Unexpected Patrix atlas size " + sprites.size());
            var states = new BlockState[]{Blocks.OAK_PLANKS.defaultBlockState(), Blocks.GLASS.defaultBlockState(),
                    Blocks.GRASS_BLOCK.defaultBlockState(), Blocks.STONE.defaultBlockState()};
            int total = 0;
            for (var state : states) for (var sprite : sprites) {
                Slice actual = (Slice) compute.invokeExact(state, sprite);
                check(rules, state, sprite, actual);
                total += actual.processors().length;
            }
            if (total == 0) throw new AssertionError("No matching CTM processors");
            StringBuilder csv = new StringBuilder("round,rules,sprites,queries,matched,elapsed_ns\n");
            for (int round = -4; round < 9; round++) {
                int seen = 0;
                long start = System.nanoTime();
                for (var state : states) for (var sprite : sprites) {
                    Slice result = (Slice) compute.invokeExact(state, sprite);
                    seen += result.processors().length;
                }
                long elapsed = System.nanoTime() - start;
                checksum = seen;
                if (seen != total) throw new AssertionError("Unstable CTM result");
                if (round >= 0) csv.append(round).append(',').append(rules.length).append(',').append(sprites.size())
                        .append(',').append(sprites.size() * states.length).append(',').append(seen)
                        .append(',').append(elapsed).append('\n');
            }
            Files.writeString(dir.resolve("ctm_probe.csv"), csv);
        } catch (Throwable failure) {
            throw new AssertionError("Patrix parity test failed", failure);
        }
    }

    // Compare processor identities, original priority order and both multipass lists.
    private static void check(ProcessorHolder[] rules, BlockState state, TextureAtlasSprite sprite, Slice actual) {
        var normal = new ArrayList<QuadProcessor>();
        var multi = new ArrayList<QuadProcessor>();
        for (var rule : rules) {
            var predicate = rule.predicates();
            if (predicate.affectsBlockStates() && !predicate.affectsBlockState(state)) continue;
            if (predicate.affectsSprites()) {
                if (!predicate.affectsSprite(sprite)) continue;
                if (predicate.isValidForMultipass()) multi.add(rule.processor());
            }
            normal.add(rule.processor());
        }
        if (!same(normal, actual.processors()) || !same(multi, actual.multipassProcessors()))
            throw new AssertionError("CTM mismatch for " + state + " " + sprite.contents().name());
    }

    private static boolean same(ArrayList<QuadProcessor> expected, QuadProcessor[] actual) {
        if (actual.length != expected.size()) return false;
        for (int i = 0; i < actual.length; i++) if (expected.get(i) != actual[i]) return false;
        return true;
    }
}
