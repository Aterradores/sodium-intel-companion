package dev.sodiumintel;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class ShadowPassPolicyTest {
    @AfterEach
    void tearDown() {
        ShadowPassPolicy.reset();
        ShadowPassPolicy.setTrackerHooksAppliedForTest(false);
    }

    @Test
    void depthOnlyShadowPolicyFailsClosedOnAnyReaderOrBlendOverride() {
        assertTrue(ShadowPassPolicy.evaluateShadowColor0OnlyForTranslucent(
                true, false, "const int shadowcolor0Format = RGBA8; void main(){}", new String[]{"void main(){}"}, new String[]{"void main(){}"}, null, false));
        assertFalse(ShadowPassPolicy.evaluateShadowColor0OnlyForTranslucent(
                false, false, "void main(){}", null, null, null, false));
        assertFalse(ShadowPassPolicy.evaluateShadowColor0OnlyForTranslucent(
                true, true, "void main(){}", null, null, null, false));
        assertFalse(ShadowPassPolicy.evaluateShadowColor0OnlyForTranslucent(
                true, false, "uniform sampler2D shadowcolor0;", null, null, null, false));
        assertFalse(ShadowPassPolicy.evaluateShadowColor0OnlyForTranslucent(
                true, false, "uniform sampler2D shadowcolor;", null, null, null, false));
        assertFalse(ShadowPassPolicy.evaluateShadowColor0OnlyForTranslucent(
                true, false, null, null, new String[]{"texture(shadowcolor0, uv)"}, null, false));
        assertFalse(ShadowPassPolicy.evaluateShadowColor0OnlyForTranslucent(
                true, false, null, new String[]{"shadowcolor0"}, null, null, false));
        assertFalse(ShadowPassPolicy.evaluateShadowColor0OnlyForTranslucent(
                true, false, null, null, null, new String[]{"shadowcolor0"}, false));
        assertFalse(ShadowPassPolicy.evaluateShadowColor0OnlyForTranslucent(
                true, false, null, null, null, null, new String[]{"texture(shadowcolor, uv)"}, false));
        assertFalse(ShadowPassPolicy.evaluateShadowColor0OnlyForTranslucent(
                true, false, null, null, null, null, new String[]{"imageLoad(shadowcolor0, ivec2(0))"}, false));
        assertFalse(ShadowPassPolicy.evaluateShadowColor0OnlyForTranslucent(
                true, false, null, null, null, null, true));
    }

    @Test
    void zeroTranslucentShadowTrackerFailsClosedWhenHooksNotAppliedOrDepthSamplersDiffer() {
        // Hooks NOT applied => MUST fail closed even if shadow pass looks clean.
        ShadowPassPolicy.setTrackerHooksAppliedForTest(false);
        ShadowPassPolicy.configurePack(true, false, true);
        ShadowPassPolicy.beginFrame();
        ShadowPassPolicy.beginShadowPass();
        ShadowPassPolicy.beginPostCopy(false);
        ShadowPassPolicy.endShadowPass();
        assertFalse(ShadowPassPolicy.shadowTex0Equals1());

        // Only partial hooks applied => MUST still fail closed.
        ShadowPassPolicy.markSodiumDrawTrackerApplied();
        ShadowPassPolicy.markIrisShadowTrackerApplied();
        ShadowPassPolicy.beginShadowPass();
        ShadowPassPolicy.beginPostCopy(false);
        ShadowPassPolicy.endShadowPass();
        assertFalse(ShadowPassPolicy.shadowTex0Equals1());

        // All hooks applied, but shadowtex0/shadowtex1 sampler configs differ => MUST fail closed.
        ShadowPassPolicy.markIrisShadowPolicyApplied();
        ShadowPassPolicy.configurePack(true, false, false);
        ShadowPassPolicy.beginShadowPass();
        ShadowPassPolicy.beginPostCopy(false);
        ShadowPassPolicy.endShadowPass();
        assertFalse(ShadowPassPolicy.shadowTex0Equals1());

        // All hooks applied & equal samplers, then next frame skips shadow pass => beginFrame clears stale true!
        ShadowPassPolicy.configurePack(true, false, true);
        ShadowPassPolicy.beginFrame();
        ShadowPassPolicy.beginShadowPass();
        ShadowPassPolicy.beginPostCopy(false);
        ShadowPassPolicy.endShadowPass();
        assertTrue(ShadowPassPolicy.shadowTex0Equals1());
        ShadowPassPolicy.beginFrame();
        assertFalse(ShadowPassPolicy.shadowTex0Equals1());
    }

    @Test
    void zeroTranslucentShadowTrackerSwitchesFrameByFrameAndFailsClosed() {
        ShadowPassPolicy.setTrackerHooksAppliedForTest(true);
        ShadowPassPolicy.configurePack(true, false, true);
        assertFalse(ShadowPassPolicy.shadowTex0Equals1());

        // Frame 1: pre-copy draws (opaque/cutout) do not mark translucent; zero post-copy draws => equal.
        ShadowPassPolicy.beginShadowPass();
        ShadowPassPolicy.markDrawIssued();
        ShadowPassPolicy.beginPostCopy(false);
        ShadowPassPolicy.endShadowPass();
        assertTrue(ShadowPassPolicy.shadowTex0Equals1());

        // Frame 2: translucent draw after copy => NOT equal (stained glass / water).
        ShadowPassPolicy.beginShadowPass();
        ShadowPassPolicy.beginPostCopy(false);
        ShadowPassPolicy.markDrawIssued();
        ShadowPassPolicy.endShadowPass();
        assertFalse(ShadowPassPolicy.shadowTex0Equals1());

        // Frame 3: DH enabled after copy => NOT equal.
        ShadowPassPolicy.beginShadowPass();
        ShadowPassPolicy.beginPostCopy(true);
        ShadowPassPolicy.endShadowPass();
        assertFalse(ShadowPassPolicy.shadowTex0Equals1());

        // Frame 4: shadow composite present => NOT equal even with zero translucent draws.
        ShadowPassPolicy.configurePack(true, true);
        ShadowPassPolicy.beginShadowPass();
        ShadowPassPolicy.beginPostCopy(false);
        ShadowPassPolicy.endShadowPass();
        assertFalse(ShadowPassPolicy.shadowTex0Equals1());

        // Frame 5: shadow pass aborted before copyPreTranslucentDepth => NOT equal.
        ShadowPassPolicy.configurePack(true, false);
        ShadowPassPolicy.beginShadowPass();
        ShadowPassPolicy.endShadowPass();
        assertFalse(ShadowPassPolicy.shadowTex0Equals1());
    }

    @Test
    void fourTapNoTranslucentShadowMatchesFullColoredShadowWhenShadowTex0Equals1() {
        Random rng = new Random(0x5917L);
        for (int i = 0; i < 10_000; i++) {
            float[] d = new float[4];
            for (int k = 0; k < 4; k++) {
                d[k] = (i % 7 == 0) ? (rng.nextBoolean() ? 0f : 1f) : rng.nextFloat();
            }
            // Original MakeUp get_colored_shadow when shadowtex1 == shadowtex0
            float sumDet = 0f;
            float sumCol = 0f;
            for (int k = 0; k < 4; k++) {
                float det = d[k];
                float black = 1.0f;
                float col = 1.0f;
                if (det < 1.0f) {
                    black = det; // shadowtex1 == shadowtex0
                    if (black != det) {
                        col = 0.25f; // unreachable
                    }
                }
                col *= black;
                sumDet += det;
                sumCol += col;
            }
            float avgDet = sumDet * 0.25f;
            float avgCol = sumCol * 0.25f;
            float orig = avgCol * (1.0f - avgDet) + 1.0f * avgDet;

            float s = (d[0] + d[1] + d[2] + d[3]) * 0.25f;
            float fast = s * (1.0f - s) + 1.0f * s;
            assertEquals(orig, fast, 1e-6f);
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "lightwind.fixtures", matches = ".+")
    void fastShadowAndDepthOnlyShadowTransformsMatchExactFixtures() throws IOException {
        int fastCount = 0;
        int depthOnlyCount = 0;
        try (var files = Files.list(Path.of(System.getProperty("lightwind.fixtures")))) {
            for (Path path : files.filter(f -> f.toString().endsWith(".glsl")).toList()) {
                String src = Files.readString(path);
                MakeUpLightWind.Stage stage = MakeUpLightWind.identify(src);
                if (stage == MakeUpLightWind.Stage.CUTOUT || stage == MakeUpLightWind.Stage.SOLID) {
                    String fast = MakeUpLightWind.terrainNoTranslucentShadow(src, true, true);
                    assertNotNull(fast);
                    String body = fast.substring(fast.indexOf("vec3 get_colored_shadow("));
                    assertFalse(body.contains("shadowtex1"));
                    assertFalse(body.contains("shadowcolor0"));
                    assertTrue(body.contains("return vec3(mix(s, 1.0f, s));"));
                    assertNull(MakeUpLightWind.terrainNoTranslucentShadow(src, false, true));
                    fastCount++;
                } else if (stage == MakeUpLightWind.Stage.SHADOW_SOLID) {
                    String dOnly = MakeUpLightWind.optimize(src, true, true, true);
                    assertFalse(dOnly.contains("iris_FragData0 ="));
                    assertFalse(dOnly.contains("texture("));
                    assertFalse(dOnly.contains("discard;"));
                    depthOnlyCount++;
                } else if (stage == MakeUpLightWind.Stage.SHADOW_CUTOUT) {
                    String dOnly = MakeUpLightWind.optimize(src, true, true, true);
                    assertFalse(dOnly.contains("iris_FragData0 ="));
                    assertTrue(dOnly.contains("discard;"));
                    depthOnlyCount++;
                }
            }
        }
        assertEquals(2, fastCount);
        assertEquals(2, depthOnlyCount);
    }
}
