package dev.sodiumintel;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadView;
import net.fabricmc.fabric.api.client.renderer.v1.sprite.SpriteFinder;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/** One handle per thread-confined CTM transform. Only the current reload owns the actual sprites. */
public final class PatrixSpriteLookup {
    private static final String FABRIC = "net.fabricmc.fabric.impl.client.renderer.SpriteFinderImpl";
    private static final boolean VERIFY = Boolean.getBoolean("sodiumintel.verify_ctm");
    private static final LongAdder hits = new LongAdder(), requests = new LongAdder(), resets = new LongAdder();
    static final int WORKERS = 32;
    private static volatile Bank current;

    // A worker that goes idle must not pin a stale finder or texture atlas.
    private Object epoch;
    private int slot;

    private static final class Bank {
        final Object epoch = new Object();
        final AtomicInteger next = new AtomicInteger();
        final CachedFinder[] entries = new CachedFinder[WORKERS];

        Bank() {
            for (int i = 0; i < entries.length; i++) entries[i] = new CachedFinder();
        }
    }

    static void reload(boolean enabled) { current = enabled ? new Bank() : null; }
    static boolean active() { return current != null; }

    CachedFinder claim() {
        Bank bank = current;
        if (bank == null) return null;
        if (epoch != bank.epoch) {
            // Exactly once per transform and generation. Never share a slot on overflow.
            slot = bank.next.getAndIncrement();
            epoch = bank.epoch;
        }
        return slot >= 0 && slot < WORKERS ? bank.entries[slot] : null;
    }

    public SpriteFinder select(SpriteFinder actual) {
        CachedFinder local = claim();
        if (local == null || actual == null) return actual;
        if (actual != local.finder) {
            if (!FABRIC.equals(actual.getClass().getName())) return actual;
            local.bind(actual);
        }
        return local;
    }

    static final class CachedFinder implements SpriteFinder {
        private SpriteFinder finder;
        private final Table<TextureAtlasSprite> table = new Table<>();

        void bind(SpriteFinder next) {
            table.clear();
            finder = next;
        }

        @Override public TextureAtlasSprite find(QuadView quad) {
            // Same order, float precision and *0.25f as Fabric Renderer API 17.0.23.
            float u = 0.0f, v = 0.0f;
            for (int i = 0; i < 4; i++) {
                u += quad.u(i);
                v += quad.v(i);
            }
            u *= 0.25f;
            v *= 0.25f;
            TextureAtlasSprite sprite = find(u, v);
            if (VERIFY && sprite != finder.find(quad)) throw new AssertionError("CTM sprite mismatch");
            return sprite;
        }

        @Override public TextureAtlasSprite find(float u, float v) {
            TextureAtlasSprite sprite = table.get(u, v);
            if (VERIFY) requests.increment();
            if (sprite == null) {
                sprite = finder.find(u, v);
                table.set(u, v, sprite);
            } else if (VERIFY) {
                hits.increment();
            }
            return sprite;
        }
    }

    static final class Table<T> {
        private final long[] keys = new long[64];
        private final Object[] values = new Object[64];

        static long key(float u, float v) {
            return ((long) Float.floatToRawIntBits(u) << 32) | (Float.floatToRawIntBits(v) & 0xffffffffL);
        }
        static int index(long key) {
            return (int) (((key ^ (key >>> 33)) * 0x9E3779B97F4A7C15L) >>> 58);
        }
        void set(float u, float v, T value) {
            long k = key(u, v);
            int i = index(k);
            keys[i] = k;
            values[i] = value;
        }
        @SuppressWarnings("unchecked")
        T get(float u, float v) {
            long k = key(u, v);
            int i = index(k);
            return keys[i] == k ? (T) values[i] : null;
        }
        void clear() { Arrays.fill(values, null); }
    }

    public static void verifiedReset() { if (VERIFY) resets.increment(); }
    public static void reportVerification() {
        if (VERIFY) IntelCompanion.LOGGER.info("Patrix CTM verified · hits={} requests={} resets={}",
                hits.sum(), requests.sum(), resets.sum());
    }
}
