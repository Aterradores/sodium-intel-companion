package dev.sodiumintel;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import static org.junit.jupiter.api.Assertions.*;

class AnvMakeUpTest {
    @Test
    void neverAcceptSimilarSourcesOrInactiveDriver() {
        String source = "waveOffsetClip is_noshadow float get_shadow(";
        assertSame(source, AnvMakeUp.optimize(source, true));
        assertFalse(AnvMakeUp.isShadow(source));
        assertFalse(AnvMakeUp.isCutout(source));
        assertNull(AnvMakeUp.staticWind(source));
        assertNull(AnvMakeUp.prepass(source));
        assertSame(source, AnvMakeUp.terrain(source));
        assertFalse(IntelHardware.anvShaders());
    }

    @Test
    @EnabledIfSystemProperty(named = "anv.fixtures", matches = ".+")
    void customPackPreservesItsInterfaceAndAlphaTest() throws IOException {
        Path samples = Path.of(System.getProperty("anv.fixtures"));
        String vert = Files.readString(samples.resolve("all-fc06a36-19790.glsl"));
        String frag = Files.readString(samples.resolve("all-d8ca77ef-12878.glsl"));
        assertNull(MakeUpLightWind.identify(vert));
        assertNull(MakeUpLightWind.identify(frag));
        assertTrue(AnvMakeUp.optimize(vert, false).contains("if (weight != 0.0f)"));
        String dead = AnvMakeUp.staticWind(vert);
        assertFalse(dead.contains("gl_Position += waveOffsetClip;"));
        assertTrue(dead.contains("isFoliage = 0.4f;"));
        assertTrue(dead.contains("invariant gl_Position;"));
        assertNull(AnvMakeUp.staticWind(vert + " "));
        String pre = AnvMakeUp.prepass(frag);
        assertTrue(pre.contains("layout(location = 5, component = 0) in vec2 texcoord;"));
        assertTrue(pre.contains("layout(location = 6, component = 0) in vec4 tintColor;"));
        assertTrue(pre.contains("clamp(alpha, 0.0f, 1.0f) > iris_draw_iris_currentAlphaTest"));
        assertFalse(pre.contains("out vec4 iris_FragData0;"));
        assertNull(AnvMakeUp.prepass(frag + " "));
        for (var file : new String[]{"all-27c95569-5977.glsl", "all-b81f601f-6053.glsl"}) {
            String original = Files.readString(samples.resolve(file));
            assertSame(original, AnvMakeUp.optimize(original, false));
            String depth = AnvMakeUp.optimize(original, true);
            assertTrue(depth.contains("if (is_noshadow > 0.98f)"));
            assertEquals(original.contains("iris_FragData0.a"), depth.contains("texcoord).a > iris_draw_iris_currentAlphaTest"));
            assertFalse(depth.contains("iris_FragData0"));
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "anv.fixtures", matches = ".+")
    void earlyAlphaPreservesAtlasGradientsAndFourShadowComparisons() throws IOException {
        Path samples = Path.of(System.getProperty("anv.fixtures"));
        String solid = Files.readString(samples.resolve("all-df895139-12802.glsl"));
        assertSame(solid, AnvMakeUp.terrain(solid));
        String source = Files.readString(samples.resolve("all-d8ca77ef-12878.glsl"));
        String changed = AnvMakeUp.terrain(source);
        String nearMiss = source + " ";
        assertSame(nearMiss, AnvMakeUp.terrain(nearMiss));
        assertEquals(4, changed.lines().filter(line -> line.contains("textureLod(sampler2DShadow(")).count());
        assertEquals(1, changed.lines().filter(line -> line.contains("texture(")).count());
        assertFalse(changed.contains("directLightStrength != 0.0f"));
        assertTrue(changed.contains("shadowValue = mix(shadowValue, 1.0f, shadowDiffuse);"));
        assertEquals(1, changed.lines().filter(line -> line.contains("discard;")).count());
        int alpha = changed.indexOf("clamp(blockColor.a, 0.0f, 1.0f) > iris_draw_iris_currentAlphaTest");
        assertTrue(alpha > changed.indexOf("texture(iris_draw_sampler2D[tex], texcoord) * tintColor"));
        assertTrue(alpha < changed.indexOf("shadowValue = get_shadow("));
    }

    @Test
    @EnabledIfSystemProperty(named = "anv.fixtures", matches = ".+")
    void customCutoutRetainsShadowOffsetsAndFogConditions() throws IOException {
        var samples = Path.of(System.getProperty("anv.fixtures"));
        String original = Files.readString(samples.resolve("all-d8ca77ef-12878.glsl")).replace("\r\n", "\n");
        String patched = AnvMakeUp.terrain(original);
        assertEquals(patched, AnvMakeUp.terrain(original.replace("\n", "\r\n")));
        assertSame(patched, AnvMakeUp.terrain(patched));
        String restored = patched.replace("textureLod(", "texture(")
                .replace("z_bias), 0.0f)).r", "z_bias))).r")
                .replace("pixelSizeY), 0.0f).rgb;", "pixelSizeY)).rgb;");
        assertEquals(original.substring(0, original.indexOf("void main()")),
                restored.substring(0, restored.indexOf("void main()")));
        int fog = original.indexOf("vec3 fog_texture;");
        int water = original.indexOf("if (iris_frameData.isEyeInWater == 0)", fog);
        assertTrue(restored.contains(original.substring(fog, water)));
        assertTrue(restored.contains(original.substring(water, original.indexOf("iris_FragData0 = blockColor;"))));
        assertTrue(restored.contains(original.substring(original.indexOf("vec3 shadow_real_pos ="), fog)));
        assertTrue(restored.indexOf("discard;") < restored.indexOf("vec3 fog_texture;"));
        assertTrue(restored.indexOf("vec3 fog_texture;") < restored.indexOf("vec3 shadow_real_pos ="));
    }

    @Test
    @EnabledIfSystemProperty(named = "low.fixtures", matches = ".+")
    void lowOnlyReordersTheAuditedCutoutAndPreservesTaaAndGloss() throws IOException {
        var samples = Path.of(System.getProperty("low.fixtures"));
        String glsl = Files.readString(samples.resolve("all-9fa02bf0-14374.glsl")).replace("\r\n", "\n");
        String solid = Files.readString(samples.resolve("all-9100c6ba-14298.glsl"));
        String water = Files.readString(samples.resolve("all-6b06e89b-23759.glsl"));
        assertSame(solid, AnvMakeUp.terrain(solid));
        assertSame(water, AnvMakeUp.terrain(water));
        assertFalse(AnvMakeUp.isCutout(glsl)); // the custom prepass is a separate specialization
        assertNull(AnvMakeUp.prepass(glsl));
        var oneChange = glsl.replace("glossPower;", "glossPower; ");
        assertNotEquals(glsl, oneChange);
        assertSame(oneChange, AnvMakeUp.terrain(oneChange));
        String patch = AnvMakeUp.terrain(glsl);
        assertNotSame(glsl, patch);
        assertSame(patch, AnvMakeUp.terrain(patch));
        assertEquals(patch, AnvMakeUp.terrain(glsl.replace("\n", "\r\n")));
        assertEquals(4, patch.lines().filter(l -> l.contains("textureLod(sampler2DShadow(")).count());
        assertEquals(1, patch.lines().filter(l -> l.contains("texture(")).count());
        assertEquals(1, patch.lines().filter(l -> l.contains("discard;")).count());
        int atlas = patch.indexOf("texture(iris_draw_sampler2D[tex], texcoord) * tintColor;");
        int alpha = patch.indexOf("clamp(blockColor.a, 0.0f, 1.0f) > iris_draw_iris_currentAlphaTest");
        assertTrue(atlas > 0 && atlas < alpha && alpha < patch.indexOf("discard;"));
        assertTrue(patch.indexOf("discard;") < patch.indexOf("vec3 fog_texture;"));
        assertTrue(patch.indexOf("fog_texture = textureLod") < patch.indexOf("vec3 shadow_real_pos ="));
        assertTrue(patch.contains(glsl.substring(glsl.indexOf("float final_gloss_power ="), glsl.indexOf("vec3 fog_texture;"))));
        assertTrue(patch.contains("float dither = shiftedDither13("));
        assertTrue(patch.contains("const uint shadowtex1 = 18u;"));
        assertTrue(patch.contains("layout(location = 8, component = 0) in vec4 tintColor;"));
        assertTrue(patch.contains(glsl.substring(glsl.indexOf("if (iris_frameData.isEyeInWater == 0)"),
                glsl.indexOf("iris_FragData0 = blockColor;"))));
    }

    @Test
    @EnabledIfSystemProperty(named = "balanced.fixtures", matches = ".+")
    void balancedUsesItsOwnSamplerIndicesAndRetainsTheDepthFallback() throws IOException {
        var samples = Path.of(System.getProperty("balanced.fixtures"));
        String glsl = Files.readString(samples.resolve("all-cc26664f-14373.glsl"));
        String patched = AnvMakeUp.terrain(glsl);
        assertNotSame(glsl, patched);
        assertSame(patched, AnvMakeUp.terrain(patched));
        assertNull(AnvMakeUp.prepass(glsl));
        assertEquals(4, patched.lines().filter(l -> l.contains("textureLod(sampler2DShadow(")).count());
        assertTrue(patched.indexOf("discard;") < patched.indexOf("float shadowValue = get_shadow("));
        assertTrue(patched.contains("const uint shadowtex1 = 15u;"));
        assertTrue(patched.contains("const uint gaux4 = 8u;"));
        String other = glsl.replace("const uint shadowtex1 = 15u;", "const uint shadowtex1 = 16u;");
        assertSame(other, AnvMakeUp.terrain(other));
        String rays = Files.readString(samples.resolve("all-3da9acc9-9752.glsl"));
        String result = MakeUpLightWind.optimizeAnvRays(rays);
        assertNotSame(rays, result);
        assertTrue(result.contains("if (textureQueryLevels("));
        assertTrue(result.contains("volumetricLight = ssGodrays(dither);"));
        assertTrue(result.contains("volumetricLight = siSingleLevelRays(dither);"));
        assertSame(result, MakeUpLightWind.optimizeAnvRays(result));
    }

    @Test
    @EnabledIfSystemProperty(named = "low.fixtures", matches = ".+")
    void lowRaysRetainAllSamplesAndSkipOnlyAtZeroWeight() throws IOException {
        var dir = Path.of(System.getProperty("low.fixtures"));
        String source = Files.readString(dir.resolve("all-360ef8f9-10016.glsl")).replace("\r\n", "\n");
        String result = MakeUpLightWind.optimizeAnvRays(source);
        String unknown = source + "\n";
        assertNotEquals(source, result);
        assertSame(unknown, MakeUpLightWind.optimizeAnvRays(unknown));
        assertSame(result, MakeUpLightWind.optimizeAnvRays(result));
        assertEquals(result, MakeUpLightWind.optimizeAnvRays(source.replace("\n", "\r\n")));
        assertTrue(result.contains(source.substring(source.indexOf("float ssGodrays("), source.indexOf("void main()"))));
        assertTrue(result.contains("dither2d, 0.0f).x).x;"));
        assertTrue(result.contains("if (textureQueryLevels("));
        assertTrue(result.contains("else if (volumetricIntensity != 0.0f && iris_frameData.rainStrength != 1.0f)"));
        assertTrue(result.contains("volumetricLight = ssGodrays(dither);"));
        assertTrue(result.contains("volumetricLight = siSingleLevelRays(dither);"));
        assertTrue(result.contains(source.substring(source.indexOf("blockColor.rgb = mix(blockColor.rgb, volumetricLightColor"))));
    }

    @Test
    @EnabledIfSystemProperty(named = "lightwind.fixtures", matches = ".+")
    void mediumRaysReuseTheExistingImplementation() throws IOException {
        var dir = Path.of(System.getProperty("lightwind.fixtures"));
        String source = Files.readString(dir.resolve("lightwind-518716bb.glsl"));
        String result = MakeUpLightWind.optimizeAnvRays(source);
        assertNotSame(source, result);
        assertEquals(MakeUpLightWind.optimize(source, true, true), result);
    }
}
