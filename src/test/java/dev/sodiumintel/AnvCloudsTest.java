package dev.sodiumintel;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

class AnvCloudsTest {
    @Test
    void damagedOrRepeatedCloudMarkersPreserveTheIncomingProgram() {
        for (boolean water : new boolean[]{false, true}) {
            String target = water ? "skyColorReflect" : "blockColor.rgb";
            String call = target + " = get_cloud(dir);";
            String source = "vec3 get_cloud(vec3 dir) { return dir; }\nvoid main() {\n" + call + "\n}";
            String current = "// AO already applied\n" + source;
            String patched = AnvClouds.patch(source, current, water);
            assertTrue(patched.contains(target + " = siCloudLevel(dir);"));
            assertSame(patched, AnvClouds.patch(source, patched, water));
            for (String broken : new String[]{
                    current.replace("vec3 get_cloud(", "vec3 missing("),
                    current.replace("void main()", "void missing()"),
                    current.replace(call, ""), current.replace(call, call + call),
                    current.replace(call, call.replace(";", "")),
                    current.replace(call, call.replace(";", "") + "\nother();"),
                    current.replace("return dir;", "return changed;"),
                    current.replace("get_cloud(dir)", "get_cloud(other)"),
                    current + "void main()", "void main() {} vec3 get_cloud() {}"}) {
                assertSame(broken, AnvClouds.patch(source, broken, water));
            }
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "low.fixtures", matches = ".+")
    void onlyKnownSkyAndWaterProgramsKeepTheOriginalMipBranch() throws Exception {
        try (var paths = Files.list(Path.of(System.getProperty("low.fixtures")))) {
            int count = 0;
            for (var p : paths.filter(path -> path.toString().endsWith(".glsl")).toList()) {
                String s = Files.readString(p).replace("\r\n", "\n");
                boolean water = p.getFileName().toString().equals("all-6b06e89b-23759.glsl");
                boolean sky = p.getFileName().toString().equals("all-252b8471-13503.glsl");
                String current = sky ? AnvLowSampling.optimize(s, true) : s;
                String result = AnvClouds.optimize(s, current, water);
                if (!water && !sky) {
                    assertSame(current, result);
                    continue;
                }
                count++;
                assertSame(current, AnvClouds.optimize(s, current, water, false));
                assertTrue(AnvClouds.optimize(s, s, water, true).contains(" = siCloudLevel("));
                assertSame(result, AnvClouds.optimize(s, result, water));
                for (String token : new String[]{"vec3 get_cloud(", "void main()", " = get_cloud(",
                        "intersection_pos += increment;", "darkCloudColor);"}) {
                    String broken = current.replace(token, "");
                    assertNotSame(current, broken);
                    assertSame(broken, AnvClouds.optimize(s, broken, water));
                }
                assertSame(current, AnvClouds.optimize(s, current, !water));
                assertSame(current, AnvClouds.optimize(s + " ", current, water));
                assertEquals(result, AnvClouds.optimize(s.replace("\n", "\r\n"), current, water));
                assertTrue(result.contains(current.substring(current.indexOf("vec3 get_cloud("),
                        current.indexOf("void main()", current.indexOf("vec3 get_cloud(")))));
                String single = result.substring(result.indexOf("vec3 siCloudLevel("),
                        result.indexOf("void main()", result.indexOf("vec3 siCloudLevel(")));
                assertFalse(single.contains("texture("));
                assertTrue(single.contains("textureLod("));
                assertTrue(single.contains("if (cloud_value >= opacity_dist) break;"));
                assertTrue(single.contains("eyeDirection.y > 0.06f"));
                assertTrue(result.contains("if (textureQueryLevels("));
                assertTrue(result.contains(" = siCloudLevel("));
                assertTrue(result.contains(" = get_cloud("));
                if (sky) assertTrue(result.contains("if (ao_att != 1.0f)"));
            }
            assertEquals(2, count);
        }
    }

    @Test
    void saturationAndFirstContactAreInvariantForPositiveContributions() {
        var random = new Random(128);
        for (int n = 0; n < 10000; n++) {
            float opacity = 1 + random.nextFloat() * 400, full = 0, bounded = 0;
            int first = -1, earlyFirst = -1;
            for (int i = 0; i < 10; i++) {
                float amount = Math.max(0, random.nextFloat() * 100 - 40);
                full += amount;
                if (first < 0 && amount > 0) first = i;
                if (bounded < opacity) {
                    bounded += amount;
                    if (earlyFirst < 0 && amount > 0) earlyFirst = i;
                }
            }
            assertEquals(first, earlyFirst);
            assertEquals(Math.min(1, full / opacity), Math.min(1, bounded / opacity));
        }
    }
}
