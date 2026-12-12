package dev.sodiumintel;

import java.nio.ByteBuffer;
import java.util.HashMap;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DrawUniformPlanTest {
    @Test void translatesAllStorageCombinationsAndIgnoresUnknownNames() {
        String[] names = {"atlasSize", "entityId", "iris_currentAlphaTest", "alphaTestRef",
                "renderStage", "gtextureId", "gtextureSize", "blendFunc"};
        var layout = new HashMap<String,Integer>();
        for (int mask = 0; mask < 256; mask++) {
            layout.clear();
            layout.put("unrelated", 1);
            layout.put("EntityID", 0);
            for (int i = 0; i < names.length; i++) if ((mask & (1 << i)) != 0) layout.put(names[i], i);
            assertEquals(mask, DrawUniformPlan.mask(layout));
        }
        assertEquals(DrawUniformPlan.ALL, DrawUniformPlan.mask(null));
    }

    @Test void auditRestoresInputBeforeRunningTheStockWriter() {
        var buffer = ByteBuffer.allocateDirect(24);
        buffer.putInt(0, 7);
        DrawUniformAudit.start(buffer.duplicate());
        buffer.putInt(0, 81);
        DrawUniformAudit.snapshot(DrawUniformPlan.ENTITY, buffer.duplicate());
        assertEquals(7, buffer.getInt(0));
        assertTrue(DrawUniformAudit.pending());
        buffer.putInt(0, 81);
        DrawUniformAudit.check(buffer.asReadOnlyBuffer());
        assertFalse(DrawUniformAudit.pending());
    }

    @Test void auditDetectsEvenOneExtraWriteAndRecovers() {
        var buffer = ByteBuffer.allocateDirect(16);
        DrawUniformAudit.start(buffer.duplicate());
        buffer.put(8, (byte) 1);
        DrawUniformAudit.snapshot(0, buffer.duplicate());
        assertThrows(IllegalStateException.class, () -> DrawUniformAudit.check(buffer));
        assertFalse(DrawUniformAudit.pending());
        DrawUniformAudit.start(buffer.slice(0,0));
        DrawUniformAudit.snapshot(0, buffer.slice(0,0));
        DrawUniformAudit.check(buffer.slice(0,0));
    }

    @Test void poolDoesNotWrapOnOversizedSnapshots() {
        var malformed = ArenaPoolPolicy.planRelease(new long[]{Long.MAX_VALUE,8,0}, new long[]{1,2,0},4,64);
        assertTrue(malformed.closeIncoming());
        var full = ArenaPoolPolicy.planRelease(new long[]{Long.MAX_VALUE,0}, new long[]{1,0},8,Long.MAX_VALUE);
        assertArrayEquals(new int[]{0}, full.evictSlots());
        assertFalse(full.closeIncoming());
    }
}
