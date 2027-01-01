package dev.sodiumintel;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MakeUpShaderPolicyTest {
    @Test
    void insertsTheInactiveWeightGuardInsideAoAndRetainsTheCallerArithmetic() throws IOException {
        String input = fixture();
        String output = MakeUpShaderPolicy.optimizeAo(input);
        assertNotSame(input, output);
        assertTrue(output.contains("float dbao(float dither, float sodiumIntelAoAttenuation) {"));
        assertTrue(output.contains("sodiumIntelAoAttenuation == 1.0f"));
        assertTrue(output.contains("return 1.0f;"));
        assertTrue(output.contains("iris_frameData.far <= iris_frameData.near * 1000000.0f"));
        assertTrue(output.contains("float final_ao = mix(dbao(dither, ao_att), 1.0f, ao_att);"));
        assertEquals(originalAoCalculation(input), originalAoCalculation(output));
        assertEquals(MakeUpShaderPolicy.functionFingerprint(input, "main"),
                MakeUpShaderPolicy.functionFingerprint(output.replace("dbao(dither, ao_att)", "dbao(dither)"), "main"));
        assertTrue(output.contains("blockColor.rgb *= final_ao;"));
        assertSame(output, MakeUpShaderPolicy.optimizeAo(output));
    }

    @Test
    void rejectsChangedAoDepthOrStrengthInsteadOfGuessing() throws IOException {
        String source = fixture();
        for (String changed : new String[]{source.replace("0.5f - checkDepth", "0.49f - checkDepth"),
                source.replace("(2.0f * iris_frameData.near)", "(4.0f * iris_frameData.near)"),
                source.replace("ambientOcclusion * 0.7f", "ambientOcclusion * 0.85f"),
                source.replace("i < 5", "i < 3")}) {
            assertSame(changed, MakeUpShaderPolicy.optimizeAo(changed));
        }
    }

    @Test
    void acceptsOnlyFormattingAndEquivalentLiteralSpelling() throws IOException {
        String input = fixture().replace("1.0f", "1.00f").replace("\t", "    ");
        assertNotSame(input, MakeUpShaderPolicy.optimizeAo(input));
    }

    @Test
    void leavesUnknownPacksAndAmbiguousSitesUntouched() throws IOException {
        String unrelated = "void main() { color = textureLod(mainTex, uv, 0.0); }";
        assertSame(unrelated, MakeUpShaderPolicy.optimizeAo(unrelated));
        String duplicate = fixture() + "\nvoid other() { float final_ao = mix(dbao(dither), 1.0, ao_att); }";
        assertSame(duplicate, MakeUpShaderPolicy.optimizeAo(duplicate));
        assertFalse(MakeUpShaderPolicy.optimizeAo(fixture()).contains("subgroup"));
    }

    @Test
    void auditedFiniteAoMixedWithOneAtFullAttenuationIsBitwiseOne() {
        int first = Float.floatToRawIntBits((float) Math.sqrt(0.3f));
        int last = Float.floatToRawIntBits(1.0f);
        int one = Float.floatToRawIntBits(1.0f);
        // Sample the representable AO interval, including both endpoints. Verify the
        // specification's mix formula, its algebraic alternative and a fused form.
        // This tests floating-point arithmetic only, not GPU texture/derivative behavior.
        for (int step = 0; step <= 16_384; step++) {
            float ao = Float.intBitsToFloat(first + (int) (((long) last - first) * step / 16_384));
            float weight = 1.0f;
            assertEquals(one, Float.floatToRawIntBits(ao * (1.0f - weight) + 1.0f * weight));
            assertEquals(one, Float.floatToRawIntBits(ao + (1.0f - ao) * weight));
            assertEquals(one, Float.floatToRawIntBits(Math.fma(1.0f - ao, weight, ao)));
        }
        // A non-finite AO value would invalidate the proof; the original operation
        // can propagate NaN even at zero weight. It is not interchangeable with 1.
        float invalidAo = Float.NaN;
        assertTrue(Float.isNaN(invalidAo * 0.0f + 1.0f));
    }

    @Test
    void recognizesTheAuditedIrisReverseDepthVariantAndKeepsItsUniformAliases() throws IOException {
        String input = fixture("/makeup/ao-9.6b-iris-1.12.3.glsl");
        assertEquals("304c3ccf00c91c69da44f3a1132c6916e8c50fa11f7c16266e3ecdce59217011",
                MakeUpShaderPolicy.functionFingerprint(input, "dbao"));
        assertEquals("1c3263c0d1b9b0a66c717248b764c50f52e68e7e38056a012367733013905151",
                MakeUpShaderPolicy.functionFingerprint(input, "ld"));
        String output = MakeUpShaderPolicy.optimizeAo(input);
        assertNotSame(input, output);
        assertTrue(output.contains("iris_frameData.near >= 0.001f"));
        assertTrue(output.contains("iris_frameData.aspectRatioInverse > 0.0f"));
        assertTrue(output.contains("final_ao = mix(dbao(dither, ao_att), 1.0f, ao_att);"));
        assertTrue(output.contains("iris_heapSamplers[1u]"));
        assertFalse(output.contains("&& near >="));
        assertEquals(MakeUpShaderPolicy.functionFingerprint(input, "ld"),
                MakeUpShaderPolicy.functionFingerprint(output, "ld"));
        assertEquals(originalAoCalculation(input), originalAoCalculation(output));
        assertSame(output, MakeUpShaderPolicy.optimizeAo(output));
    }

    @Test
    void rejectsChangedIrisSamplerOrDepthContractsWithoutParsingUintAsDecimal() throws IOException {
        String input = fixture("/makeup/ao-9.6b-iris-1.12.3.glsl");
        for (String changed : new String[]{input.replace("iris_heapSamplers[1u]", "iris_heapSamplers[2u]"),
                input.replace("1.0f - textureLod", "0.9f - textureLod"),
                input.replace("iris_frameData.near", "differentFrame.near")}) {
            assertSame(changed, MakeUpShaderPolicy.optimizeAo(changed));
        }
    }

    @Test
    void rejectsExternalResourceDeclarationsAndCallerShadowing() throws IOException {
        String input = fixture();
        for (String changed : new String[]{input.replace("const uint depthtex0 = 6u", "const uint depthtex0 = 14u"),
                input.replace("uniform texture2D iris_heap_sampler2D", "uniform texture3D iris_heap_sampler2D"),
                input.replace("void main() {", "void main() {\n float iris_frameData = 1.0f;"),
                input.replace("uniform iris_FrameUniforms", "buffer iris_FrameUniforms")}) {
            assertNotSame(input, changed);
            assertSame(changed, MakeUpShaderPolicy.optimizeAo(changed));
        }
    }

    @Test
    void rejectsBuiltinAndMacroOverridesEvenWhenAoBodiesAreUnchanged() throws IOException {
        String input = fixture();
        for (String override : new String[]{
                "float sqrt(float value) { return -1.0f; }",
                "float/**/sqrt(float value) { return -1.0f; }",
                "float mix(float x, float y, float a) { return x; }",
                "#define sqrt(value) (value)",
                "#define iris_frameData differentFrame",
                "#define depthtex0 colortex1",
                "precision mediump float;"}) {
            String changed = input.replace("float ld(float depth)", override + "\nfloat ld(float depth)");
            assertEquals(MakeUpShaderPolicy.functionFingerprint(input, "dbao"),
                    MakeUpShaderPolicy.functionFingerprint(changed, "dbao"));
            assertSame(changed, MakeUpShaderPolicy.optimizeAo(changed));
        }
    }

    @Test
    void preservesNumericTokenKindsAndRejectsUnauditedRawPackExcerpts() throws IOException {
        String input = fixture();
        String integerDivision = input.replace("1.0f / 5", "1 / 5");
        assertFalse(MakeUpShaderPolicy.functionFingerprint(input, "dbao")
                .equals(MakeUpShaderPolicy.functionFingerprint(integerDivision, "dbao")));
        assertSame(integerDivision, MakeUpShaderPolicy.optimizeAo(integerDivision));
        String raw = fixture("/makeup/ao-9.6b.glsl");
        assertSame(raw, MakeUpShaderPolicy.optimizeAo(raw));
    }

    @Test
    void enforcesExactSupportedIrisVersion() {
        assertTrue(MakeUpShaderPolicy.isSupportedIrisVersion("1.12.3+mc26.3"));
        assertFalse(MakeUpShaderPolicy.isSupportedIrisVersion(null));
        assertFalse(MakeUpShaderPolicy.isSupportedIrisVersion(""));
        assertFalse(MakeUpShaderPolicy.isSupportedIrisVersion("1.12.2+mc26.3"));
        assertFalse(MakeUpShaderPolicy.isSupportedIrisVersion("1.12.4+mc26.3"));
    }

    private static String fixture() throws IOException {
        return fixture("/makeup/ao-9.6b-iris-1.12.3.glsl");
    }

    private static String originalAoCalculation(String source) {
        int start = source.indexOf("float ambientOcclusion =", source.indexOf("float dbao("));
        int end = source.indexOf("vec3 get_cloud", start);
        return source.substring(start, end);
    }

    private static String fixture(String name) throws IOException {
        try (var input = MakeUpShaderPolicyTest.class.getResourceAsStream(name)) {
            org.junit.jupiter.api.Assumptions.assumeTrue(input != null, "Optional local MakeUp fixture " + name);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
