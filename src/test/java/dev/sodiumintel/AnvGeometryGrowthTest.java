package dev.sodiumintel;

import dev.sodiumintel.mixin.IntelMixinPlugin;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static dev.sodiumintel.AnvGeometryGrowth.*;
import static dev.sodiumintel.DriverPlan.Feature.ANV_GEOMETRY;
import static org.junit.jupiter.api.Assertions.*;

class AnvGeometryGrowthTest {
    @Test void onlyTheEmptyBootstrapArenaChanges() {
        long memory = 32L*1024*MIB;
        assertEquals(320*MIB,choose(32*MIB,0,1,12,memory,memory/4));
        for (int count : new int[]{0,2,3,10})
            assertEquals(32*MIB,choose(32*MIB,0,count,12,memory,memory/4));
        for (long size : new long[]{1,20*MIB,32*MIB,Long.MAX_VALUE})
            assertEquals(32*MIB,choose(32*MIB,size,1,12,memory,memory/4));
        for (long offered : new long[]{0,16*MIB,128*MIB,512*MIB})
            assertEquals(offered,choose(offered,0,1,12,memory,memory/4));
    }

    @Test void memoryAndViewDistanceGuardsFailClosed() {
        long gib=1024*MIB;
        for (long ram : new long[]{-1,0,8*gib,16*gib-1})
            assertEquals(32*MIB,choose(32*MIB,0,1,12,ram,3*gib));
        for (long free : new long[]{-1,0,gib,2*gib-1})
            assertEquals(32*MIB,choose(32*MIB,0,1,12,16*gib,free));
        for (int distance : new int[]{2,5,8,11,13,32})
            assertEquals(32*MIB,choose(32*MIB,0,1,distance,16*gib,4*gib));
    }

    @Test void honorsVersionVetoAndDriver() {
        var settings = new IntelSettings.Values(true,false,IntelSettings.Mode.AUTO,Map.of());
        String name="dev.sodiumintel.mixin.AnvGeometryGrowthMixin";
        var linux=DriverPlan.startup(settings,"Linux");
        assertTrue(new IntelMixinPlugin(linux,s->{},s->"0.9.4+mc26.3").shouldApplyMixin("",name));
        assertFalse(new IntelMixinPlugin(linux,s->{},s->"other").shouldApplyMixin("",name));
        assertFalse(DriverPlan.startup(settings,"Windows 11").has(ANV_GEOMETRY));
        assertFalse(linux.forDevice(true,false,false).has(ANV_GEOMETRY));
        assertFalse(DriverPlan.startup(settings.withChoice(ANV_GEOMETRY,IntelSettings.Choice.OFF),
                "Linux").has(ANV_GEOMETRY));
    }
}
