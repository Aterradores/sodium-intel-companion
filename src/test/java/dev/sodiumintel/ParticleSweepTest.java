package dev.sodiumintel;

import java.util.Map;
import java.util.Random;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ParticleSweepTest {
    @Test
    void extentMatchesVanillaAcrossChunkAndBlockBoundaries() {
        var random = new Random(12345);
        for (int i = 0; i < 5000; i++) {
            double x = (i % 65 - 32) + switch (i % 5) {
                case 0 -> 0;
                case 1 -> 1e-7;
                case 2 -> -1e-7;
                default -> random.nextDouble();
            };
            double dx = random.nextDouble() * 2 - 1;
            var box = new AABB(x, -1, -1, x + 0.2, 1, 1);
            var moved = box.expandTowards(dx, 0, 0);
            assertEquals((int)Math.floor(moved.minX - 1e-7), ParticleSweep.low(box.minX, dx));
            assertEquals((int)Math.floor(moved.maxX + 1e-7), ParticleSweep.high(box.maxX, dx));
        }
    }

    @Test
    void onlySmallSweepsUseTheFastPath() {
        assertTrue(ParticleSweep.small(-1, 0));
        assertTrue(ParticleSweep.small(0, 0));
        assertFalse(ParticleSweep.small(-1, 1));
        assertFalse(ParticleSweep.small(1, 0));
        assertFalse(ParticleSweep.small(Integer.MIN_VALUE, Integer.MAX_VALUE));
    }

    @Test
    void requiresLinuxAndAmbientPlan() {
        var settings = new IntelSettings.Values(true, false, IntelSettings.Mode.AUTO, Map.of());
        assertTrue(DriverPlan.startup(settings, "Linux").allowsMixin("AnvParticleMixin"));
        assertFalse(DriverPlan.startup(settings, "Windows 11").allowsMixin("AnvParticleMixin"));
        var off = settings.withChoice(DriverPlan.Feature.AMBIENT_PLAN, IntelSettings.Choice.OFF);
        assertFalse(DriverPlan.startup(off, "Linux").allowsMixin("AnvParticleMixin"));
    }
}
