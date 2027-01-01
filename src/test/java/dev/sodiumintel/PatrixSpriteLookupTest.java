package dev.sodiumintel;

import java.util.Set;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PatrixSpriteLookupTest {
    @Test void onlyExactPairsHitAndResetCannotLeakAcrossFinders() {
        var slot = new PatrixSpriteLookup.Table<Object>();
        var sprite = new Object();
        assertNull(slot.get(0,0));
        slot.set(0.75f, 0.50f, sprite);
        assertSame(sprite, slot.get(0.75f, 0.50f));
        assertNull(slot.get(Math.nextUp(0.75f), 0.50f));
        assertNull(slot.get(0.75f, Math.nextDown(0.50f)));
        slot.set(-0.0f, 0, sprite);
        assertNull(slot.get(0.0f, 0));
        assertSame(sprite, slot.get(-0.0f, 0));
        slot.clear();
        assertNull(slot.get(-0.0f,0));
    }

    @Test void collidingCentersNeverReuseEachOthersSprite() {
        var table = new PatrixSpriteLookup.Table<String>();
        float[] first = new float[64];
        int collisions = 0;
        for (int i = 1; i < 1024; i++) {
            float x = i / 1024f;
            int index = PatrixSpriteLookup.Table.index(PatrixSpriteLookup.Table.key(x, 0.25f));
            table.set(x, 0.25f, "sprite");
            assertEquals("sprite", table.get(x, 0.25f));
            if (first[index] != 0) {
                assertNull(table.get(first[index], 0.25f));
                collisions++;
            }
            first[index] = x;
        }
        assertTrue(collisions > 900);
    }

    @Test void newGenerationDoesNotInheritTablesAndExcessTransformsFallBack() {
        var first = new PatrixSpriteLookup();
        PatrixSpriteLookup.reload(true);
        try {
            var entry = first.claim();
            assertNotNull(entry);
            assertSame(entry, first.claim());
            var claims = new java.util.HashSet<>();
            claims.add(entry);
            for (int i = 1; i < PatrixSpriteLookup.WORKERS; i++) {
                var next = new PatrixSpriteLookup().claim();
                assertNotNull(next);
                assertTrue(claims.add(next));
            }
            var extra = new PatrixSpriteLookup();
            assertNull(extra.claim());
            assertNull(extra.claim());
            PatrixSpriteLookup.reload(true);
            assertNotSame(entry, first.claim());
            assertNotNull(extra.claim());
        } finally {
            PatrixSpriteLookup.reload(false);
        }
        assertNull(first.claim());
    }

    @Test void reloadWithoutEligibleRulesSwitchesBothPathsOff() {
        String[] rules = {"a"};
        var tile = Identifier.fromNamespaceAndPath("test","ctm");
        PatrixCtmIndex.reload(rules, k -> Set.of(tile), true, false);
        assertTrue(PatrixCtmIndex.active());
        PatrixCtmIndex.reload(rules, k -> Set.of(tile), false, false);
        assertFalse(PatrixCtmIndex.active());
        PatrixCtmIndex.reload(rules, k -> null, true, false);
        assertFalse(PatrixCtmIndex.active());
    }
}
