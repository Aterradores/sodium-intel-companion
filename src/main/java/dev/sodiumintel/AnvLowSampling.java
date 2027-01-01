package dev.sodiumintel;

/** Bloom, TAA and ambient occlusion on Iris 1.12.3 and the exact MakeUp 9.6b Low program. */
public final class AnvLowSampling {
    private AnvLowSampling() {}

    private static final String DEFERRED = "5473b247bb77d3ec6d87fd493b4dee8f9338f35a9be7f9af4d506c2ce016c2cd";
    private static final String LOW = "31df447208e8874202f13667f2b9e760d600522594b272163cfa3e2656a1c3f7";
    private static final String DITHER =
            "float dither = shiftedSemiblue(vec4(gl_FragCoord.xy, 1.0f - gl_FragCoord.z, gl_FragCoord.w).xy);";

    // Move the bloom grid with the pack frame index. The 4x4 seed covers whole 2x2 quads.
    // The base image and TAA history always remain per pixel.
    private static final String COHERENT = """
            int siFrame = iris_frameData.frameMod;
            vec2 siShift = vec2((siFrame & 1) * 2, siFrame & 2);
            vec2 siTile = floor((gl_FragCoord.xy + siShift) * 0.25f);
            float siSeed = shiftedSemiblue(siTile + 0.5f);
            float siNoise = fract(dot(gl_FragCoord.xy, vec2(0.754877666f, 0.569840291f)));
            float dither = fract(siSeed + (siNoise - 0.5f) * 0.002f);
            """;

    public static String temporal(String source) {
        String s = source.replace("\r\n", "\n");
        if (!"e390d88d4567c9c5d36424a0af3f14802997d189ed50c4b408adaea6f7d59c0e".equals(MakeUpShaderPolicy.hash(s))) return source;
        int start = s.indexOf("vec3 left = textureLod(");
        int end = s.indexOf("vec3 colorMax =", start);
        // Use the interpolated UV rather than assuming an orientation for the framebuffer.
        String image = "sampler2D(iris_heap_sampler2D[colortex1], iris_heapSamplers[3u])";
        StringBuilder taps = new StringBuilder("ivec2 siSize = textureSize(" + image + ", 0);\n"
                + "ivec2 siP = ivec2(texcoord * vec2(siSize));\n");
        String[] names = {"left", "right", "down", "up", "ul", "ur", "dl", "dr"};
        int[] x = {-1, 1, 0, 0, -1, 1, -1, 1}, y = {0, 0, -1, 1, 1, 1, -1, -1};
        for (int i = 0; i < names.length; i++) {
            taps.append("vec3 ").append(names[i]).append(" = texelFetch(").append(image)
                    .append(", clamp(siP + ivec2(").append(x[i]).append(",").append(y[i])
                    .append("), ivec2(0), siSize - 1), 0).rgb;\n");
        }
        return s.substring(0, start) + taps + s.substring(end);
    }

    public static String optimize(String source, boolean ao) {
        return optimize(source, ao, false);
    }

    public static String optimize(String source, boolean ao, boolean quads) {
        if (!source.contains(DITHER)) return source;
        String glsl = source.replace("\r\n", "\n");
        if (ao) {
            if (!DEFERRED.equals(MakeUpShaderPolicy.hash(glsl))) return source;
            int first = glsl.indexOf("float linearDepth = vec4(");
            int last = glsl.indexOf("float handCheck", first);
            glsl = (glsl.substring(0, first) + glsl.substring(last))
                    .replace("float dbao(float dither)", "float dbao(float dither, float depth, float linearDepth)")
                    .replace("handCheck = linearDepth <", "handCheck = depth <")
                    .replace("linearDepth = ld(linearDepth);", "");
            return glsl.replace("float final_ao = mix(dbao(dither), 1.0f, ao_att);", """
                    float final_ao = 1.0f;
                    if (ao_att != 1.0f) {
                        vec2 siOffset = vec2((iris_frameData.frameMod & 1) * 2, iris_frameData.frameMod & 2);
                        float siAo = shiftedSemiblue(floor((gl_FragCoord.xy + siOffset) * 0.25f) + 0.5f);
                        siAo = fract(siAo + (dither - 0.5f) * 0.004f);
                        final_ao = mix(dbao(siAo, depth, linearDepth), 1.0f, ao_att);
                    }
                    """);
        }
        if (!LOW.equals(MakeUpShaderPolicy.hash(glsl))) return source;
        if (!quads) return glsl.replace(DITHER, COHERENT);
        // Each lane handles one direction per ring. All lanes reach both swaps.
        int start = glsl.indexOf("blurSample += textureLod(");
        int end = glsl.indexOf("}", start);
        String quad = """
                vec2 siAxis = (gl_SubgroupInvocationID & 2u) == 0u ? offset : offset2;
                vec2 siDelta = (gl_SubgroupInvocationID & 1u) == 0u ? siAxis : -siAxis;
                blurSample += textureLod(sampler2D(iris_heap_sampler2D[(image).x], iris_heapSamplers[(image).y]), coords + siDelta, iris_frameData.softLod).rgb;
                """;
        glsl = glsl.substring(0, start) + quad + glsl.substring(end);
        return glsl.replace(DITHER, COHERENT)
                .replace("#version 450 core", "#version 450 core\n#extension GL_KHR_shader_subgroup_quad : require\n#extension GL_KHR_shader_subgroup_basic : require")
                .replace("blurSample /=", "blurSample += subgroupQuadSwapHorizontal(blurSample); blurSample += subgroupQuadSwapVertical(blurSample); blurSample /=");
    }
}
