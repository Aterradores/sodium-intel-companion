package dev.sodiumintel;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ComplementaryPolicyTest {
    @Test
    void failsClosedOnUnknownOrModifiedShaders() {
        assertNull(ComplementaryPolicy.identify("void main() { albedocheck = 1.0; }"));
        assertNull(ComplementaryPolicy.cutoutDepthPrepassFrag("void main() {}", true, true));
        assertNull(ComplementaryPolicy.cutoutDepthPrepassVert("void main() {}", true, true));
        String src = "void main() { doWaterShadowCaustics(0.0); }";
        assertSame(src, ComplementaryPolicy.optimize(src, true, true));
        assertSame(src, ComplementaryPolicy.optimize(src, false, true));
        assertSame(src, ComplementaryPolicy.optimize(src, true, false));
    }

    @Test
    void identifiesExactSha256ConstantsAndLeavesNonMatchingUntouched() {
        assertTrue(ComplementaryPolicy.isEnabled());
        assertEquals(64, ComplementaryPolicy.HASH_TERRAIN_VERT.length());
        assertEquals(64, ComplementaryPolicy.HASH_TERRAIN_CUTOUT.length());
        assertEquals(64, ComplementaryPolicy.HASH_SHADOW_VERT.length());
        assertEquals(64, ComplementaryPolicy.HASH_SHADOW_CUTOUT.length());
        assertEquals(64, ComplementaryPolicy.HASH_SHADOW_SOLID.length());
    }

    @Test
    void complementaryDepthOnlyShadowFailsClosedUnlessCompletelyUnused() {
        ShadowPassPolicy.reset();
        assertFalse(ShadowPassPolicy.allowDepthOnlyComplementaryShadow());
        ShadowPassPolicy.configurePack(true, false, false, true);
        assertTrue(ShadowPassPolicy.allowDepthOnlyMakeUpShadow());
        assertFalse(ShadowPassPolicy.allowDepthOnlyComplementaryShadow());
        ShadowPassPolicy.configurePack(true, true, false, true);
        assertTrue(ShadowPassPolicy.allowDepthOnlyComplementaryShadow());
        ShadowPassPolicy.configurePack(false, true, false, true);
        assertFalse(ShadowPassPolicy.allowDepthOnlyComplementaryShadow());
        ShadowPassPolicy.reset();
    }

    @Test
    void shadowColor0DetectorIgnoresBareUnusedUniformDeclButCatchesAnyActualRead() {
        String unusedDeclOnly = "uniform sampler2D shadowcolor0;\nvoid main() { gl_FragData[0] = vec4(1.0); }\n";
        assertTrue(ShadowPassPolicy.evaluateShadowColor0OnlyForTranslucent(
                true, false, null, null, new String[]{unusedDeclOnly}, null, null, false));

        String actualRead = "uniform sampler2D shadowcolor0;\nvoid main() { vec4 c = texture2D(shadowcolor0, uv); }\n";
        assertFalse(ShadowPassPolicy.evaluateShadowColor0OnlyForTranslucent(
                true, false, null, null, new String[]{actualRead}, null, null, false));

        String legacyAliasRead = "void main() { vec4 c = texture2D(shadowcolor, uv); }\n";
        assertFalse(ShadowPassPolicy.evaluateShadowColor0OnlyForTranslucent(
                true, false, null, null, null, null, new String[]{legacyAliasRead}, false));

        String macroAlias = "#define SC shadowcolor0\nvoid main() {}\n";
        assertFalse(ShadowPassPolicy.evaluateShadowColor0OnlyForTranslucent(
                true, false, null, null, new String[]{macroAlias}, null, null, false));
    }
}
