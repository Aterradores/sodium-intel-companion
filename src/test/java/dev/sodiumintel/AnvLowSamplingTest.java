package dev.sodiumintel;

import dev.sodiumintel.mixin.IntelMixinPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import static dev.sodiumintel.DriverPlan.Feature.*;
import static dev.sodiumintel.IntelSettings.Choice.OFF;
import static org.junit.jupiter.api.Assertions.*;

class AnvLowSamplingTest {
    @Test
    void samplingRequiresVerifiedMesaAndSupportedIris() {
        var options = new IntelSettings.Values(true, false, IntelSettings.Mode.AUTO, Map.of())
                .withChoice(ANV_TERRAIN, OFF).withChoice(ANV_SUN_RAYS, OFF);
        var hook = "dev.sodiumintel.mixin.MakeUpShaderCompilerMixin";
        var features = List.of(ANV_BLOOM, ANV_DBAO, ANV_CLOUDS);
        for (var feature : features) {
            var selected = options;
            for (var other : features) if (other != feature) selected = selected.withChoice(other, OFF);
            var plan = DriverPlan.startup(selected, "Linux");
            assertTrue(plan.forDevice(true, false, true).has(feature));
            assertTrue(plan.allowsMixin("MakeUpShaderCompilerMixin"));
            assertFalse(new IntelMixinPlugin(plan, ignored -> {}, id -> "unsupported")
                    .shouldApplyMixin("test", hook));
            assertFalse(plan.forDevice(false, false, true).has(feature));
            assertFalse(plan.forDevice(true, true, false).has(feature));
            assertFalse(DriverPlan.startup(selected, "Windows 11").has(feature));
            assertFalse(DriverPlan.startup(selected.withChoice(feature, OFF), "Linux")
                    .allowsMixin("MakeUpShaderCompilerMixin"));
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "low.fixtures", matches = ".+")
    void onlyExactLowProgramsCanChange() throws Exception {
        var dir = Path.of(System.getProperty("low.fixtures"));
        try (var files = Files.list(dir)) {
            int changes = 0;
            for (var file : files.filter(p -> p.toString().endsWith(".glsl")).toList()) {
                String original = Files.readString(file).replace("\r\n", "\n");
                boolean ao = file.getFileName().toString().equals("all-252b8471-13503.glsl");
                boolean bloom = file.getFileName().toString().equals("all-2d9ce40a-7886.glsl");
                String result = AnvLowSampling.optimize(original, ao);
                if (!ao && !bloom) {
                    assertSame(original, result);
                    continue;
                }
                changes++;
                assertNotEquals(original, result);
                assertSame(original, AnvLowSampling.optimize(original, !ao));
                assertSame(result, AnvLowSampling.optimize(result, ao));
                String other = original + "\n";
                assertSame(other, AnvLowSampling.optimize(other, ao));
                assertEquals(result, AnvLowSampling.optimize(original.replace("\n", "\r\n"), ao));
                String marker = ao ? "float dbao(" : "void main()";
                assertTrue(result.startsWith(original.substring(0, original.indexOf(marker))));
                assertEquals(original.substring(original.indexOf("blockColor = clamp(")),
                        result.substring(result.indexOf("blockColor = clamp(")));
                if (ao) {
                    assertTrue(result.contains("get_cloud(eyeDirection, blockColor.rgb, bright, dither,"));
                    assertTrue(result.contains("if (ao_att != 1.0f)"));
                    assertTrue(result.contains("i < 5;"));
                    assertTrue(result.contains("dbao(siAo, depth, linearDepth)"));
                    assertFalse(result.contains("linearDepth = ld(linearDepth);"));
                    assertTrue(result.contains("offset = vec2(cos(n), sin(n)) * ditherSample * scaleFactor;"));
                } else {
                    String quad = AnvLowSampling.optimize(original, false, true);
                    assertSame(other, AnvLowSampling.optimize(other, false, true));
                    assertSame(quad, AnvLowSampling.optimize(quad, false, true));
                    assertTrue(quad.contains("subgroupQuadSwapHorizontal"));
                    assertTrue(quad.contains("subgroupQuadSwapVertical"));
                    assertTrue(quad.contains("blurSample /= (3.0f * 4.0f)"));
                    assertFalse(result.contains("subgroupQuad"));
                    assertTrue(result.contains("samplesQuantity = int(3.0f)"));
                    assertEquals(4, result.lines().filter(l -> l.contains("blurSample += textureLod")).count());
                    assertTrue(result.contains("uvec2(colortex0, 3u), texcoord, dither"));
                }
            }
            assertEquals(2, changes);
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "low.fixtures", matches = ".+")
    void temporalKeepsHistoryAndMasks() throws Exception {
        String s = Files.readString(Path.of(System.getProperty("low.fixtures"), "all-3307e21d-17456.glsl"));
        String result = AnvLowSampling.temporal(s);
        assertEquals(8, result.lines().filter(line -> line.contains("texelFetch(")).count());
        assertEquals(s.substring(s.indexOf("vec3 colorMax")), result.substring(result.indexOf("vec3 colorMax")));
        assertSame(result, AnvLowSampling.temporal(result));
        String modified = s + "// altered";
        assertSame(modified, AnvLowSampling.temporal(modified));
    }
}
