package dev.sodiumintel;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;

import static dev.sodiumintel.MakeUpLightWind.Stage;
import static org.junit.jupiter.api.Assertions.*;

class MakeUpLightWindTest {
    @Test
    void unrelatedAndPartialShadersKeepTheirIdentity() {
        for (String s : List.of("", "void main(){}", "waveOffsetClip", "ssGodrays(",
                "get_colored_shadow( iris_draw_sampler2D[tex] iris_FragData0.a > iris_draw_iris_currentAlphaTest")) {
            assertNull(MakeUpLightWind.identify(s));
            assertSame(s, MakeUpLightWind.optimize(s, true, true));
        }
    }

    @Test
    void leafWeightsAndProjectedMotionMatchAcrossWeatherAndPhases() {
        Random random = new Random(10018);
        for (int entity : new int[]{10175, 10176, 10031, 10059, 10018}) {
            for (int i = 0; i < 4096; i++) {
                boolean upper = random.nextBoolean();
                boolean anchored = random.nextBoolean();
                float sky = i % 5 == 0 ? 0 : random.nextFloat();
                float rain = i % 3 == 0 ? 1 : random.nextFloat();
                float weight = upper ? 1 : 0;
                if (entity == 10176) weight += 1;
                else if (entity == 10018) weight = .3f;
                else if (entity == 10059 && (weight > .9f || !anchored)) weight = 1;
                float next = entity == 10018 ? .3f : (upper ? 1 : 0)
                        + (entity == 10176 || (entity == 10059 && !anchored && !upper) ? 1 : 0);
                weight *= sky * sky;
                next *= sky * sky;
                assertEquals(weight, next);
                double phase = random.nextDouble(-1000, 1000);
                float amplitude = .03f + rain * .05f;
                float x = (float) (Math.sin(phase) + Math.sin(phase * .25)) * weight * amplitude;
                float z = (float) (Math.cos(phase) + Math.cos(phase * 1.5)) * weight * amplitude;
                for (int row = 0; row < 4; row++) {
                    float m0 = random.nextFloat(-4, 4), m2 = random.nextFloat(-4, 4);
                    float position = random.nextFloat(-256, 256);
                    float expected = position + (m0 * x + random.nextFloat() * 0 + m2 * z + random.nextFloat() * 0);
                    float actual = next == 0 ? position : position + (m0 * x + m2 * z);
                    assertEquals(expected, actual, 0f);
                }
            }
        }
    }

    @Test
    void onlyExactZeroContributionCanBypassTheFourRays() {
        for (float intensity : new float[]{0f, 1e-6f, .25f, 1f}) {
            for (float rain : new float[]{0f, .5f, Math.nextDown(1f), 1f}) {
                for (int hits = 0; hits <= 4; hits++) {
                    float rays = hits * .25f;
                    float fast = intensity != 0f && rain != 1f ? rays : 0f;
                    assertEquals(color(rays, rain, intensity), color(fast, rain, intensity));
                }
            }
        }
    }

    private static float color(float rays, float rain, float intensity) {
        float weight = intensity * (rays * .5f + .5f) * (1 - rain);
        return .76f * (1 - weight) + .4f * rays * weight;
    }

    @Test
    void bypassRequiresBothDirectLightAndMaterialToBeInactiveUnlessShadowFullyFaded() {
        for (float s : new float[]{0f, .3f, 1f}) {
            for (float fade : new float[]{0f, .5f, Math.nextDown(1f), 1f}) {
                for (float direct : new float[]{0, .7f}) {
                    for (float gloss : new float[]{0, .4f}) {
                        float lit = .6f * direct + .6f * gloss;
                        float mixed = s * (1 - fade) + fade;
                        float fast = fade != 1f && (direct != 0 || gloss != 0) ? mixed : 1f;
                        assertEquals(mixed * lit, fast * lit);
                    }
                }
            }
        }
        // Use the original exponent path for zero or negative gloss powers.
        for (float angle : new float[]{0, Math.nextDown(.5f), .5f, Math.nextUp(.5f), .75f, 1}) {
            for (float power : new float[]{0, .1f, 3, 6, 100}) {
                double original = Math.pow(Math.clamp(angle * 2 - 1, 0f, 1f), power);
                assertEquals(original, angle <= .5f && power > 0 ? 0 : original);
            }
        }
    }

    @Test
    void heldLightsAtBothRadiusBoundariesKeepTheirFalloff() {
        for (float offset : new float[]{0f, .5f}) {
            float radius = (1f - offset) * 15f;
            for (float distance : new float[]{0f, Math.nextDown(radius), radius, Math.nextUp(radius), 128f}) {
                float hand = 1f - Math.clamp(distance * .06666666666666667f + offset, 0f, 1f);
                double brightness = hand * Math.sqrt(hand) + Math.pow(hand * 1.17f, 6);
                for (float ambient : new float[]{0, .1f, .9f}) {
                    double original = Math.max(ambient, brightness);
                    assertEquals(original, hand == 0 ? ambient : original);
                }
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "lightwind.fixtures", matches = ".+")
    void exactIrisOutputIsTheOnlyInputAcceptedEvenDuringConcurrentCompiles() throws IOException {
        var counts = new EnumMap<Stage, Integer>(Stage.class);
        var jobs = new ArrayList<CompletableFuture<Void>>();
        try (var files = Files.list(Path.of(System.getProperty("lightwind.fixtures")))) {
            for (Path path : files.filter(f -> f.toString().endsWith(".glsl")).toList()) {
                String source = Files.readString(path);
                Stage stage = MakeUpLightWind.identify(source);
                if (stage == null) {
                    assertSame(source, MakeUpLightWind.optimize(source, true, true));
                    continue;
                }
                counts.merge(stage, 1, Integer::sum);
                String result = MakeUpLightWind.optimize(source, true, true);
                assertSame(source, MakeUpLightWind.optimize(source, false, true));
                assertSame(source, MakeUpLightWind.optimize(source, true, false));
                assertSame(result, MakeUpLightWind.optimize(result, true, true));
                String modified = source.replace("void main()", "void main( )");
                assertNotEquals(source, modified);
                assertSame(modified, MakeUpLightWind.optimize(modified, true, true));
                assertEquals(result, MakeUpLightWind.optimize(source.replace("\n", "\r\n"), true, true));
                for (int i = 0; i < 4; i++) {
                    jobs.add(CompletableFuture.runAsync(() ->
                            assertEquals(result, MakeUpLightWind.optimize(source, true, true))));
                }
                switch (stage) {
                    case LOW -> {
                        assertTrue(result.contains("mat4 siClipMatrix = "));
                        assertTrue(result.contains("gl_Position = siClipMatrix * "));
                        assertTrue(result.contains("vec4 waveOffsetClip = siClipMatrix * "));
                        assertFalse(result.contains("else if (iris_Entity.x == 10018.0f)"));
                        assertTrue(result.contains("if (!siLeaves)"));
                        assertTrue(result.indexOf("if (isFoliageEntity) {") < result.indexOf("vec4 viewPosition = "));
                        assertFalse(result.contains("zenithSkyColor = rgbToXyz("));
                        assertTrue(result.contains("if (handDistance != 0.0f)"));
                        assertEquals(wave(source), wave(result));
                    }
                    case LOW_CUTOUT, LOW_SOLID -> {
                        String main = result.substring(result.lastIndexOf("void main()"));
                        assertTrue(main.contains("bool siSingleFog = textureQueryLevels("));
                        assertTrue(main.contains("textureLod(sampler2D(iris_heap_sampler2D[gaux4], iris_heapSamplers[2u])"));
                        if (stage == Stage.LOW_CUTOUT) {
                            assertTrue(main.contains("if (siSingleFog && !(clamp(blockColor.a, 0.0f, 1.0f) > iris_draw_iris_currentAlphaTest))"));
                            assertTrue(main.indexOf("discard;") < main.indexOf("vec3 realLight ="));
                        } else {
                            assertFalse(main.contains("discard;"));
                        }
                    }
                    case FOLIAGE -> {
                        assertTrue(result.contains("if (weight != 0.0f)"));
                        assertTrue(result.contains("bool isFoliageEntity = (siLeaves || "));
                        assertEquals(2, mentions(result, "if (!siLeaves)"));
                        assertTrue(result.contains(source.substring(source.indexOf("vec3 waveOffsetWorld ="),
                                source.indexOf("gl_Position += waveOffsetClip;") + "gl_Position += waveOffsetClip;".length())));
                        assertTrue(result.contains("if (handDistance != 0.0f)"));
                        assertEquals(1, mentions(result, "weight = 0.3f;"));
                        assertTrue(result.contains("weight += 1.0f;"));
                        assertTrue(result.contains("fract(worldpos.y + 0.0675f) > 0.01f"));
                        assertEquals(wave(source), wave(result));
                    }
                    case CUTOUT, SOLID -> {
                        for (String name : List.of("shadowtex0", "shadowtex1", "shadowColor0")) {
                            assertTrue(source.contains("const bool " + name + "Mipmap = false;"));
                        }
                        assertEquals(13, mentions(result, "textureLod("));
                        assertTrue(result.contains("vec2 siSinCos = vec2(cos(dither), sin(dither));"));
                        assertTrue(result.contains("directLightStrength != 0.0f || material != 0.0f"));
                        assertTrue(result.contains("astroAlignment <= 0.5f && glossPower > 0.0f"));
                        String main = result.substring(result.lastIndexOf("void main()"));
                        assertTrue(main.indexOf("float material =") < main.indexOf("get_colored_shadow("));
                        assertTrue(main.indexOf("shiftedDither13(") > main.indexOf("directLightStrength != 0.0f || material != 0.0f"));
                        if (stage == Stage.CUTOUT) {
                            assertTrue(main.contains("clamp(blockColor.a, 0.0f, 1.0f) > iris_draw_iris_currentAlphaTest"));
                            assertEquals(1, mentions(main, "discard;"));
                            assertTrue(main.lastIndexOf("texture(") < main.indexOf("discard;"));
                            assertTrue(main.indexOf("discard;") < main.indexOf("get_colored_shadow("));
                            assertTrue(main.indexOf("discard;") < main.indexOf("gaux4"));
                        } else {
                            assertFalse(main.contains("discard;"));
                        }
                    }
                    case SHADOW_VERT -> {
                        String body = result.substring(result.indexOf("void iris_depthMain()"));
                        assertFalse(body.contains("shadowModelViewInverse"));
                        assertFalse(body.contains("shadowProjectionInverse"));
                        assertTrue(body.contains("gl_Position = vec4(2.0f, 2.0f, 2.0f, 1.0f);"));
                        assertTrue(body.contains("gl_Position = (iris_toMinusOneToOne(u_ProjectionMatrix) * u_ModelViewMatrix) * getVertexPosition();"));
                    }
                    case SHADOW_CUTOUT -> {
                        assertFalse(result.contains("is_water > 0.98f"));
                        assertFalse(result.contains("is_noshadow > 0.98f"));
                        assertEquals(1, mentions(result, "discard;"));
                        assertTrue(result.indexOf("discard;") < result.indexOf("iris_FragData0 = blockColor;"));
                    }
                    case SHADOW_SOLID -> {
                        assertFalse(result.contains("is_water > 0.98f"));
                        assertFalse(result.contains("is_noshadow > 0.98f"));
                        assertFalse(result.contains("discard;"));
                    }
                    case SUN_RAYS -> {
                        assertTrue(result.contains("textureQueryLevels("));
                        assertTrue(result.contains("volumetricIntensity != 0.0f && iris_frameData.rainStrength != 1.0f"));
                        assertTrue(result.contains("dither2d, 0.0f)"));
                        assertTrue(result.contains(source.substring(source.indexOf("float ssGodrays("), source.indexOf("void main()"))));
                        assertEquals(2, mentions(result, "for (int i = 0; i < 4; i++)"));
                    }
                }
            }
        }
        jobs.forEach(CompletableFuture::join);
        if (counts.containsKey(Stage.LOW)) {
            assertEquals(2, counts.get(Stage.LOW));
            if (counts.containsKey(Stage.LOW_CUTOUT)) {
                assertEquals(1, counts.get(Stage.LOW_CUTOUT));
                assertEquals(1, counts.get(Stage.LOW_SOLID));
            }
        } else {
            assertEquals(4, counts.get(Stage.FOLIAGE));
            assertEquals(1, counts.get(Stage.CUTOUT));
            assertEquals(1, counts.get(Stage.SOLID));
            assertEquals(1, counts.get(Stage.SUN_RAYS));
            assertEquals(1, counts.get(Stage.SHADOW_VERT));
            assertEquals(1, counts.get(Stage.SHADOW_CUTOUT));
            assertEquals(1, counts.get(Stage.SHADOW_SOLID));
        }
    }

    private static int mentions(String input, String needle) {
        return (input.length() - input.replace(needle, "").length()) / needle.length();
    }

    private static String wave(String source) {
        int start = source.indexOf("vec3 wave_move(");
        return source.substring(start, source.indexOf("\n}", start) + 2);
    }
}
