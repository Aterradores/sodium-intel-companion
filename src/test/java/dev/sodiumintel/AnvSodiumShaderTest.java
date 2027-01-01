package dev.sodiumintel;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

import static dev.sodiumintel.AnvSodiumShader.*;
import static org.junit.jupiter.api.Assertions.*;

class AnvSodiumShaderTest {
    private static String shader(String path) throws IOException {
        try (var input = AnvSodiumShaderTest.class.getResourceAsStream("/assets/sodium/" + path)) {
            assertNotNull(input);
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test void restrictToOriginalSodiumResources() throws IOException {
        for (String path : new String[]{FRAGMENT, FOG}) {
            String source = shader(path);
            String edited = source + "\n";
            assertSame(edited, optimize(path, edited));
            assertSame(source, optimize("custom", source));
            assertEquals(optimize(path, source), optimize(path, source.replace("\n", "\r\n")));
            String transformed = optimize(path, source);
            assertNotEquals(source, transformed);
            assertSame(transformed, optimize(path, transformed));
        }
    }

    @Test void preserveCutoutFilteringAndCustomIncludes() throws IOException {
        String source = shader(FRAGMENT);
        String result = optimize(FRAGMENT, source);
        assertTrue(optimize(FOG, shader(FOG)).startsWith("#define SODIUM_INTEL_LINEAR_FOG_094\n"));
        assertTrue(result.contains("&& defined(SODIUM_INTEL_LINEAR_FOG_094)\n    if (factor >= 1.0"));
        assertTrue(result.contains("vec4 color = sampleNearest(u_BlockTex, v_TexCoord, u_TexelSize);"));
        assertTrue(result.contains("#else\n    vec4 color = u_UseRGSS ? sampleRGSS("));
        assertTrue(result.contains("return textureGrad(source, uv, du, dv);"));
        assertEquals(source.substring(source.indexOf("color *= v_Color;")), result.substring(result.indexOf("color *= v_Color;")));
    }
}
