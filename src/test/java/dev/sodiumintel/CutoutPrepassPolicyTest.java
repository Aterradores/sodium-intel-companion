package dev.sodiumintel;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class CutoutPrepassPolicyTest {
    @AfterEach
    void tearDown() {
        CutoutPrepassPolicy.reset();
        CutoutPrepassPolicy.endEqualDepthBuild();
    }

    @Test
    void cutoutPrepassFailsClosedUntilPackReadyAndExcludesShadowAndNonCutout() {
        assertFalse(CutoutPrepassPolicy.isPackReady());
        assertFalse(CutoutPrepassPolicy.canRunMainCutoutPrepass(false, true, false));

        CutoutPrepassPolicy.markPackReady();
        assertTrue(CutoutPrepassPolicy.isPackReady());
        assertTrue(CutoutPrepassPolicy.canRunMainCutoutPrepass(false, true, false));
        // Exclude shadow pass, solid (non-discard), and translucent
        assertFalse(CutoutPrepassPolicy.canRunMainCutoutPrepass(false, true, true));
        assertFalse(CutoutPrepassPolicy.canRunMainCutoutPrepass(false, false, false));
        assertFalse(CutoutPrepassPolicy.canRunMainCutoutPrepass(true, true, false));

        // Re-entrancy guard during PREPASS and EQUAL_SHADE
        CutoutPrepassPolicy.beginPrepass();
        assertTrue(CutoutPrepassPolicy.isPrepassActive());
        assertFalse(CutoutPrepassPolicy.isEqualShadeActive());
        assertFalse(CutoutPrepassPolicy.canRunMainCutoutPrepass(false, true, false));

        CutoutPrepassPolicy.beginEqualShade();
        assertFalse(CutoutPrepassPolicy.isPrepassActive());
        assertTrue(CutoutPrepassPolicy.isEqualShadeActive());
        assertFalse(CutoutPrepassPolicy.canRunMainCutoutPrepass(false, true, false));

        CutoutPrepassPolicy.end();
        assertFalse(CutoutPrepassPolicy.isActive());
        assertTrue(CutoutPrepassPolicy.canRunMainCutoutPrepass(false, true, false));

        // Reset clears readiness (pack reload / destroy)
        CutoutPrepassPolicy.reset();
        assertFalse(CutoutPrepassPolicy.isPackReady());
        assertFalse(CutoutPrepassPolicy.canRunMainCutoutPrepass(false, true, false));
    }

    @Test
    void equalDepthBuildFlagIsThreadLocal() throws InterruptedException {
        assertFalse(CutoutPrepassPolicy.isBuildingEqualDepth());
        CutoutPrepassPolicy.beginEqualDepthBuild();
        assertTrue(CutoutPrepassPolicy.isBuildingEqualDepth());
        boolean[] otherThreadSaw = new boolean[1];
        Thread t = new Thread(() -> otherThreadSaw[0] = CutoutPrepassPolicy.isBuildingEqualDepth());
        t.start();
        t.join();
        assertFalse(otherThreadSaw[0]);
        CutoutPrepassPolicy.endEqualDepthBuild();
        assertFalse(CutoutPrepassPolicy.isBuildingEqualDepth());
    }

    @Test
    @EnabledIfSystemProperty(named = "lightwind.fixtures", matches = ".+")
    void makeUpCutoutDepthPrepassMatchesExactCutoutFixtureOnly() throws IOException {
        int matched = 0;
        try (var files = Files.list(Path.of(System.getProperty("lightwind.fixtures")))) {
            for (Path path : files.filter(f -> f.toString().endsWith(".glsl")).toList()) {
                String src = Files.readString(path);
                String prepass = MakeUpLightWind.cutoutDepthPrepass(src, true, true);
                if (MakeUpLightWind.identify(src) == MakeUpLightWind.Stage.CUTOUT) {
                    assertNotNull(prepass);
                    assertTrue(prepass.contains("iris_draw_iris_currentAlphaTest"));
                    assertTrue(prepass.contains("discard;"));
                    assertFalse(prepass.contains("iris_FragData0"));
                    assertFalse(prepass.contains("shadowtex"));
                    assertNull(MakeUpLightWind.cutoutDepthPrepass(src, false, true));
                    matched++;
                } else {
                    assertNull(prepass);
                }
            }
        }
        assertEquals(1, matched);
    }

    @Test
    @EnabledIfSystemProperty(named = "lightwind.fixtures", matches = ".+")
    void makeUpFoliageDepthPrepassStripsDeadVaryingsAndMatchesExactVertexFixtureOnly() throws IOException {
        int matched = 0;
        try (var files = Files.list(Path.of(System.getProperty("lightwind.fixtures")))) {
            for (Path path : files.filter(f -> f.toString().endsWith(".glsl")).toList()) {
                String src = Files.readString(path);
                String prepassVert = MakeUpLightWind.foliageDepthPrepass(src, true, true);
                if (prepassVert != null) {
                    assertTrue(prepassVert.contains("wave_move("));
                    assertTrue(prepassVert.contains("gl_Position.xy += iris_frameData.taaOffset * gl_Position.w;"));
                    assertTrue(prepassVert.contains("gl_Position.z = 0.5f * (gl_Position.w - gl_Position.z);"));
                    assertTrue(prepassVert.contains("layout(location = 7, component = 0) out vec2 texcoord;"));
                    assertTrue(prepassVert.contains("layout(location = 8, component = 0) out vec4 tintColor;"));
                    assertFalse(prepassVert.contains("out vec3 shadowPos;"));
                    assertFalse(prepassVert.contains("decodeOct24(iris_Normal)"));
                    assertFalse(prepassVert.contains("texelFetch("));
                    assertFalse(prepassVert.contains("get_shadow_pos(shadowWorld)"));
                    assertNull(MakeUpLightWind.foliageDepthPrepass(src, false, true));
                    matched++;
                }
            }
        }
        assertEquals(1, matched);
    }
}
