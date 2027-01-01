package dev.sodiumintel;

/** Exact Sodium 0.9.4 resources. RGSS and unknown fog includes retain their original code. */
public final class AnvSodiumShader {
    public static final String FRAGMENT = "shaders/blocks/block_layer_opaque.fsh";
    public static final String FOG = "shaders/include/fog.glsl";
    public static final String DEFINE = "SODIUM_INTEL_NON_RGSS_094";
    private static final String FRAGMENT_ID = "06c1bd05a0ee34fdedd1fded1e73f57b08b20637b124a7c555d81eec26b5bdf3";
    private static final String FOG_ID = "227b3af21c134de0285c2b77a1e444a1c78c3f69de021c8dd0d7170e2c2bc0a6";
    private static final String KNOWN_FOG = "SODIUM_INTEL_LINEAR_FOG_094";

    private AnvSodiumShader() {}

    public static String optimize(String path, String source) {
        String glsl = source.replace("\r\n", "\n");
        if (path.equals(FOG) && FOG_ID.equals(MakeUpShaderPolicy.hash(glsl))) {
            // Scope the marker to the actual include in this resource load. Never
            // infer its identity from a previous reload or a concurrent worker.
            return "#define " + KNOWN_FOG + "\n" + glsl;
        }
        if (!path.equals(FRAGMENT) || !FRAGMENT_ID.equals(MakeUpShaderPolicy.hash(glsl))) return source;
        int start = glsl.indexOf("vec4 color = u_UseRGSS");
        int end = glsl.indexOf(';', start) + 1;
        // Match the exact textureGrad path. Neither sampler nor mip selection changes.
        String nearest = glsl.substring(glsl.indexOf(" : sampleNearest(", start) + 3, end);
        String result = glsl.substring(0, start) + "\n#ifdef " + DEFINE + "\n    vec4 color = " + nearest
                + "\n#else\n    " + glsl.substring(start, end) + "\n#endif\n" + glsl.substring(end);
        // Both linear fog factors and the section fade are zero in this interval.
        return result.replace("return _linearFog(",
                "\n#if defined(" + DEFINE + ") && defined(" + KNOWN_FOG + ")\n"
                + "    if (factor >= 1.0 && v_FragDistance.y <= u_EnvironmentFog.x && v_FragDistance.x <= u_RenderFog.x)\n"
                + "        return color;\n#endif\n    return _linearFog(");
    }
}
