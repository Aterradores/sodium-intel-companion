package dev.sodiumintel;

import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import org.junit.jupiter.api.Test;
import dev.sodiumintel.mixin.AmbientSamplerAccess;
import net.minecraft.world.attribute.EnvironmentAttributeLayer;
import java.util.List;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class CpuRenderTest {
    @Test
    void customAndTimeDependentLayersStayOnTheNativeSampler() {
        record Sample(boolean sodiumIntel$positional, Object sodiumIntel$base,
                      List<EnvironmentAttributeLayer<?>> sodiumIntel$layers) implements AmbientSamplerAccess {}
        EnvironmentAttributeLayer.Positional<Object> custom = (base,pos,interpolator) -> {
            throw new AssertionError("A custom layer must not be invoked during plan discovery");
        };
        EnvironmentAttributeLayer.TimeBased<Object> clock = (base,tick) -> base;
        assertNull(AmbientParticlePlan.create(new Sample(true, List.of(), List.of(clock))));
        assertNull(AmbientParticlePlan.create(null));
        assertNull(AmbientParticlePlan.create(new Object()));
        assertNull(AmbientParticlePlan.create(new Sample(false, List.of(), List.of(custom))));
        assertNull(AmbientParticlePlan.create(new Sample(true, List.of(), List.of())));
        assertNull(AmbientParticlePlan.create(new Sample(true, List.of(), List.of(custom, custom))));
        assertNull(AmbientParticlePlan.create(new Sample(true, null, List.of(custom))));
        assertNull(AmbientParticlePlan.create(new Sample(true, List.of(), List.of(custom))));
    }

    @Test
    void phaseNamesRoundTripWithRootLocaleAndSeparateKeys() {
        var table = new PhaseNameTable(4);
        String[] samples = {"SKY", "TERRAIN_CUTOUT_MIPPED", "BLOCK_ENTITIES", "RAIN_SNOW"};
        for (int i=0;i<samples.length;i++) {
            var input=samples[i];
            assertNull(table.lower(i,input));
            var lower=input.toLowerCase(Locale.ROOT);
            assertSame(lower, table.rememberLower(i,input,lower));
            assertSame(lower,table.lower(i,new String(input)));
            var text=lower.replace('_',' ');
            var title=org.apache.commons.lang3.StringUtils.capitalize(text);
            assertNull(table.title(i,text));
            assertSame(title,table.rememberTitle(i,text,title));
            assertEquals(title,table.title(i,new String(text)));
            assertNull(table.lower(i,input+" changed"));
            assertNull(table.title(i,text+" changed"));
            assertNull(new PhaseNameTable(4).title(i,text));
        }
        assertEquals("Terrain cutout mipped",table.title(1,"terrain cutout mipped"));
        assertNull(table.title(2,"terrain cutout mipped"));
    }

    @Test
    void viewReflectsMutationIncludingSameSizeReplacementAndCannotWriteToBindings() {
        Map<String,Integer> m = new LinkedHashMap<>();
        m.put("x",1);m.put("y",2);
        var saved = new RenderView(m,Collections.unmodifiableMap(m));
        var values = saved.view().values();
        m.put("x",5);m.remove("y");m.put("z",7);
        assertArrayEquals(new Object[]{5,7},values.toArray());
        assertArrayEquals(new Object[]{"x","z"},saved.view().keySet().toArray());
        assertThrows(UnsupportedOperationException.class,saved.view()::clear);
        assertSame(m,saved.source());
        assertNotSame(new LinkedHashMap<>(m),saved.source());
        m.clear();
        assertTrue(values.isEmpty());
    }

    @Test
    void tinyTexelPassGrowsIndependentlyWithoutLosingOrDuplicatingHandles() {
        var small = new Object2LongOpenHashMap<String>(1);
        var fresh = new Object2LongOpenHashMap<String>(1);
        var standard = new Object2LongOpenHashMap<String>();
        for (int pass=0;pass<3;pass++) {
            for (int i=0;i<128;i++) {
                String key = "buffer" + i;
                long value = 0x100000000L + i;
                assertEquals(standard.put(key,value),small.put(key,value));
                assertEquals(value,small.computeLongIfAbsent(key,k -> { throw new AssertionError(k); }));
                assertEquals(standard,small);
            }
            assertTrue(fresh.isEmpty());
            small.clear();
            standard.clear();
            assertEquals(standard,small);
        }
    }
}
