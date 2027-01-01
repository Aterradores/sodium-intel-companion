package dev.sodiumintel;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class WindPausePolicyTest {
    @AfterEach
    void tearDown() {
        WindPausePolicy.reset();
    }

    @Test
    void zoomFactorRespondsToSpyglassAndModsInSingleFrame() {
        float base70 = WindPausePolicy.DEFAULT_BASE_PROJ_Y;
        assertEquals(1.0f, WindPausePolicy.computeZoomFactor(base70, base70), 1e-4f);
        // Wider FOV (e.g. 90 deg -> m11=1.0) clamps at 1.0x (never shrinks below base radius)
        assertEquals(1.0f, WindPausePolicy.computeZoomFactor(1.0f, base70), 1e-4f);
        // 3x zoom mod
        assertEquals(3.0f, WindPausePolicy.computeZoomFactor(base70 * 3.0f, base70), 1e-3f);
        // Spyglass (~10x zoom)
        float spyglassM11 = WindPausePolicy.baseProjYForFov(7.0);
        float spyZoom = WindPausePolicy.computeZoomFactor(spyglassM11, base70);
        assertTrue(spyZoom > 10.0f && spyZoom < 15.0f, "spyZoom=" + spyZoom);
        // NaN/Inf fail-closed to 1.0
        assertEquals(1.0f, WindPausePolicy.computeZoomFactor(Float.NaN, base70));
        assertEquals(1.0f, WindPausePolicy.computeZoomFactor(Float.POSITIVE_INFINITY, base70));
    }

    @Test
    void regionAndSectionClassificationGuaranteesZeroPopInvariant() {
        WindPausePolicy.markPackReady();
        float base70 = WindPausePolicy.DEFAULT_BASE_PROJ_Y;
        WindPausePolicy.updateFrame(base70, 0.0, 64.0, 0.0);
        assertEquals(WindPausePolicy.baseRadius(), WindPausePolicy.effectiveRadius(), 1e-4f);

        // Origin region [0..128, 0..64, 0..128] straddles 48-block radius -> MIXED
        assertEquals(WindPausePolicy.Zone.MIXED, WindPausePolicy.classifyRegion(0, 0, 0));
        // Far region [128..256, 0..64, 0..128] has minDist=128 > 48 -> ALL_STATIC
        assertEquals(WindPausePolicy.Zone.ALL_STATIC, WindPausePolicy.classifyRegion(128, 0, 0));
        // Section [0..16, 64..80, 0..16] is near -> WIND
        assertFalse(WindPausePolicy.isSectionStatic(0, 64, 0));
        // Section [32..48, 64..80, 0..16] touches dist=32 <= 48 -> WIND (strictly zero-pop!)
        assertFalse(WindPausePolicy.isSectionStatic(32, 64, 0));
        // Section [64..80, 64..80, 0..16] has minDist=64 > 48 -> STATIC
        assertTrue(WindPausePolicy.isSectionStatic(64, 64, 0));

        // Activating 4x zoom expands effectiveRadius to 192 blocks in a single frame!
        int genBefore = WindPausePolicy.stateGeneration();
        WindPausePolicy.updateFrame(base70 * 4.0f, 0.0, 64.0, 0.0);
        assertTrue(WindPausePolicy.stateGeneration() > genBefore);
        assertEquals(WindPausePolicy.baseRadius() * 4.0f, WindPausePolicy.effectiveRadius(), 1e-3f);
        assertFalse(WindPausePolicy.isSectionStatic(64, 64, 0));
        assertNotEquals(WindPausePolicy.Zone.ALL_STATIC, WindPausePolicy.classifyRegion(128, 0, 0));
    }

    @Test
    void glslFadeSnippetContainsZoomAndSmoothstep() {
        String glsl = WindPausePolicy.glslFadeDeclarations("length(viewPosition.xyz)");
        assertTrue(glsl.contains("iris_frameData.gbufferProjection[1][1]"));
        assertTrue(glsl.contains("smoothstep("));
        assertTrue(glsl.contains("siWindFade"));
    }

    @Test
    @EnabledIfSystemProperty(named = "lightwind.fixtures", matches = ".+")
    void makeUpStaticWindStripsWaveMoveWhileKeepingFoliageLighting() throws IOException {
        int matched = 0;
        try (var files = Files.list(Path.of(System.getProperty("lightwind.fixtures")))) {
            for (Path file : files.toList()) {
                String src = Files.readString(file);
                String staticVert = MakeUpLightWind.staticWindVert(src, true, true);
                if (staticVert != null) {
                    matched++;
                    assertFalse(staticVert.contains("wave_move(worldpos"), "STATIC must not invoke wave_move");
                    assertFalse(staticVert.contains("waveOffsetClip"), "STATIC must not apply waveOffsetClip");
                    assertTrue(staticVert.contains("isFakeEmmisor"), "STATIC must preserve isFakeEmmisor declaration");
                    assertTrue(staticVert.contains("isFoliage = 0.4f;"), "Medium STATIC must preserve foliage lighting");
                    String prepassStatic = MakeUpLightWind.foliageDepthPrepassStatic(src, true, true);
                    assertNotNull(prepassStatic);
                    assertFalse(prepassStatic.contains("wave_move(worldpos"), "Prepass STATIC must not call wave_move");
                    assertFalse(prepassStatic.contains("if (isFoliageEntity)"), "Prepass STATIC must strip foliage wind branch");
                }
            }
        }
        assertTrue(matched >= 1, "Expected at least one MakeUp Sodium terrain vertex fixture");
    }
}
