package dev.sodiumintel;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import static org.junit.jupiter.api.Assertions.*;

class AnvColorMipsTest {
    @Test
    @EnabledIfSystemProperty(named = "low.fixtures", matches = ".+")
    void changesOnlyTwoExactColorKernelsAndPreservesTheirFallbackAndBarriers() throws Exception {
        var root = Path.of(System.getProperty("low.fixtures"));
        int matched = 0;
        try (var paths = Files.list(root)) {
            for (var path : paths.filter(p -> p.toString().endsWith(".glsl")).toList()) {
                String source = Files.readString(path).replace("\r\n", "\n");
                String result = AnvColorMips.optimize(source);
                boolean even = path.getFileName().toString().equals("all-8c330552-25050.glsl");
                boolean area = path.getFileName().toString().equals("all-159936c7-3863.glsl");
                if (!even && !area) {
                    assertSame(source, result);
                    continue;
                }
                matched++;
                assertNotEquals(source, result);
                assertTrue(result.contains(even ? "initialMips == 1u" : "sourceSize.x >= 3"));
                assertTrue(result.contains(even ? "SpdDownsample(gl_WorkGroupID.xy" : "reduceArea(tex, sourceSize, 0)"));
                assertEquals(source.substring(source.lastIndexOf("finishMipmaps(")),
                        result.substring(result.lastIndexOf("finishMipmaps(")));
                assertEquals(result, AnvColorMips.optimize(source.replace("\n", "\r\n")));
                String altered = source + "\n";
                assertSame(altered, AnvColorMips.optimize(altered));
                assertSame(result, AnvColorMips.optimize(result));
            }
        }
        assertEquals(2, matched);
    }

    @Test
    void eachWorkgroupCoversItsEntireTileExactlyOnce() {
        boolean[] visited = new boolean[32 * 32];
        for (int lane = 0; lane < 256; lane++) {
            for (int i = 0; i < 4; i++) {
                int index = (lane & 31) + 32 * ((lane >> 5) + i * 8);
                assertFalse(visited[index]);
                visited[index] = true;
            }
        }
        for (boolean pixel : visited) assertTrue(pixel);
    }

    @Test
    void oddAxisWeightsMatchIntegerOverlapIncludingLastPixel() {
        for (int width : new int[]{3, 5, 85, 341, 683, 1365, 1919, 3839}) {
            int n = width / 2;
            for (int i = 0; i < n; i++) {
                int start = i * width, end = start + width;
                int[] weights = {n - i, n, i + 1};
                for (int j = 0; j < 3; j++) {
                    int x = 2 * i + j;
                    assertEquals(Math.min(end, (x + 1) * n) - Math.max(start, x * n), weights[j]);
                }
                assertEquals(width, weights[0] + weights[1] + weights[2]);
            }
        }
    }
}
