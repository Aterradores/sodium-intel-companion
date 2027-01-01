package dev.sodiumintel;

/** MakeUp 9.6b Low. Stop a cloud column only when no later tap can change its color. */
public final class AnvClouds {
    private AnvClouds() {}
    private static final String SKY = "5473b247bb77d3ec6d87fd493b4dee8f9338f35a9be7f9af4d506c2ce016c2cd";
    private static final String WATER = "50d9bec42f986a6fedb22d730872a7deeb91eebb47ca40079a882de361750e6a";
    private static final String NOISE = "sampler2D(iris_heap_sampler2D[gaux2], iris_heapSamplers[0u])";

    private static final String FUNCTION = "vec3 get_cloud(";
    private static final String MAIN = "void main()";

    public static String optimize(String original, String result, boolean water) {
        return optimize(original, result, water, true);
    }

    public static String optimize(String original, String result, boolean water, boolean enabled) {
        if (!enabled) return skip(result, water, "disabled");
        String source = original.replace("\r\n", "\n");
        if (!(water ? WATER : SKY).equals(MakeUpShaderPolicy.hash(source))) return skip(result, water, "fingerprint");
        return patch(source, result, water);
    }

    private static String skip(String result, boolean water, String reason) {
        IntelCompanion.LOGGER.info("SODIUMINTEL_ANV_CLOUDS stage={} status=skipped reason={}",
                water ? "water" : "sky", reason);
        return result;
    }

    // The hash authenticates the input, not the possibly rewritten AO program.
    static String patch(String source, String result, boolean water) {
        String s = result.replace("\r\n", "\n");
        int start = s.indexOf(FUNCTION);
        if (start < 0 || start != s.lastIndexOf(FUNCTION) || s.contains("siCloudLevel("))
            return skip(result, water, "function");
        int end = s.indexOf(MAIN);
        if (end < 0 || end <= start || end != s.lastIndexOf(MAIN)) return skip(result, water, "main");
        String target = water ? "skyColorReflect = get_cloud(" : "blockColor.rgb = get_cloud(";
        int call = s.indexOf(target, end);
        if (call < 0 || call != s.lastIndexOf(target)) return skip(result, water, "call");
        int semi = s.indexOf(';', call);
        int newline = s.indexOf('\n', call);
        if (semi < 0 || (newline >= 0 && semi >= newline)) return skip(result, water, "terminator");

        int after = semi + 1;
        String full = s.substring(start, end);
        String line = s.substring(call, after);
        if (!source.contains(full + MAIN) || !source.contains(line)) return skip(result, water, "modified_clouds");
        // Never introduce a divergent break in a shader using implicit derivatives.
        // The first contact supplies density and later positive increments are clamped.
        String single = full.replace("vec3 get_cloud(", "vec3 siCloudLevel(")
                .replace("eyeDirection.y > 0.0f", "eyeDirection.y > 0.06f")
                .replace("float current_value = texture(", "float current_value = textureLod(")
                .replace("0.0016666666666666666f)).r;", "0.0016666666666666666f), 0.0f).r;")
                .replace("intersection_pos += increment;", "if (cloud_value >= opacity_dist) break;\nintersection_pos += increment;");
        IntelCompanion.LOGGER.info("SODIUMINTEL_ANV_CLOUDS stage={} status=applied reason=matched",
                water ? "water" : "sky");
        if (water) IntelCompanion.LOGGER.info("ANV Low reflected clouds applied");
        return s.substring(0, end) + single + s.substring(end, call) +
                "if (textureQueryLevels(" + NOISE + ") == 1) {\n" +
                line.replace("get_cloud(", "siCloudLevel(") + "\n} else {\n" + line + "\n}" + s.substring(after);
    }
}
