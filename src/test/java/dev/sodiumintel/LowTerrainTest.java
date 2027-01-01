package dev.sodiumintel;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import static dev.sodiumintel.DriverPlan.Feature.AMBIENT_PLAN;
import static org.junit.jupiter.api.Assertions.*;

class LowTerrainTest {
    @Test
    void collisionsFollowAmbientPlan() {
        var options = new IntelSettings.Values(true, false, IntelSettings.Mode.AUTO, Map.of());
        assertTrue(DriverPlan.startup(options, "Linux").allowsMixin("AnvCollisionShapeMixin"));
        assertFalse(DriverPlan.startup(options.withChoice(AMBIENT_PLAN, IntelSettings.Choice.OFF), "Linux")
                .allowsMixin("AnvCollisionShapeMixin"));
    }

    @Test
    @EnabledIfSystemProperty(named = "low.fixtures", matches = ".+")
    void onlyThreeKnownProgramsChange() throws Exception {
        int changed = 0;
        try (var files = Files.list(Path.of(System.getProperty("low.fixtures")))) {
            for (var path : files.filter(p -> p.toString().endsWith(".glsl")).toList()) {
                String original = Files.readString(path).replace("\r\n", "\n");
                String result = LowTerrain.optimize(original);
                if (result == original) continue;
                changed++;
                assertEquals(result, LowTerrain.optimize(original.replace("\n", "\r\n")));
                String modified = original + "// other pack";
                assertSame(modified, LowTerrain.optimize(modified));
                assertSame(result, LowTerrain.optimize(result));
                switch (path.getFileName().toString()) {
                    case "all-b5be360a-20469.glsl" -> {
                        assertTrue(result.contains("if (weight != 0.0f)"));
                        assertTrue(result.contains("gl_Position += waveOffsetClip;"));
                    }
                    case "all-9100c6ba-14298.glsl", "all-9fa02bf0-14374.glsl" -> {
                        assertEquals(4, result.split("textureLod\\(sampler2DShadow", -1).length - 1);
                        assertTrue(result.contains("vec2(-siRot.y, siRot.x)"));
                        assertTrue(result.contains("isEndPortal > 0.5f"));
                        if (original.contains("iris_FragData0.a >")) {
                            assertTrue(result.contains("clamp(blockColor.a, 0.0f, 1.0f) > iris_draw_iris_currentAlphaTest"));
                            assertTrue(result.indexOf("discard;") < result.indexOf("float shadowValue ="));
                        }
                    }
                    default -> fail(path.toString());
                }
            }
        }
        assertEquals(3, changed);
    }
}
