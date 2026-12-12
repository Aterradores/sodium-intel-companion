package dev.sodiumintel;

/**
 * MakeUp 9.6b medium, after Iris has finished its Vulkan transformation.
 * This runs on shader compilation, never on a draw or a frame. A full SHA-256
 * covers uniforms, samplers, the alpha test and every caller. No partial match.
 */
public final class MakeUpLightWind {
    public enum Stage { FOLIAGE, CUTOUT, SOLID, SUN_RAYS }

    private MakeUpLightWind() {}

    public static boolean candidate(String source) {
        return source.contains("waveOffsetClip") || source.contains("ssGodrays(")
                || (source.contains("get_colored_shadow(") && source.contains("vec2 u_TexCoordShrink;"));
    }

    public static Stage identify(String source) {
        if (!candidate(source)) return null;
        return switch (MakeUpShaderPolicy.hash(source.replace("\r\n", "\n"))) {
            // Sodium terrain and the two matching Iris terrain variants.
            case "be7c587f3690afc908b4b369f2d8a17b43d001b72546f025a9d761a175082bf6",
                 "e6d1f736cdcfdbc196182881f6136953592f01bc8f42efd31a75e973da64a958",
                 "be676f611e3fd3fc1ad20c19530fdb35a7770db5ecdde16350d7d3df234a1181",
                 "929892dbe79cc0ae500014f33ce4bd4d2609696faad6e330d984b971e2c56483" -> Stage.FOLIAGE;
            case "d2fac4359facd267c824a976f50941b31e92700f62be69479b8573037512724a" -> Stage.CUTOUT;
            case "05e5dac2714e79f1013c429f2023b3c2af33653ab5842e65077317c837934228" -> Stage.SOLID;
            case "fe2ec3bb243acfe05b97a2dd2344f2b4f954f2e6c6d38badd66a0ca3ee38818d" -> Stage.SUN_RAYS;
            default -> null;
        };
    }

    public static String optimize(String source, boolean enabled, boolean windowsIntelVulkan) {
        if (!enabled || !windowsIntelVulkan) return source;
        Stage stage = identify(source);
        if (stage == null) return source;
        String glsl = source.replace("\r\n", "\n");
        return switch (stage) {
            case FOLIAGE -> foliage(glsl);
            case CUTOUT, SOLID -> terrain(glsl, stage == Stage.CUTOUT);
            case SUN_RAYS -> rays(glsl);
        };
    }

    private static String foliage(String s) {
        // Leaves override the UV test unconditionally. Retain the test and the
        // two exceptions for other plants, including upper double-height grass.
        int weight = s.indexOf("float weight = float(");
        int scale = s.indexOf("weight *= lmcoord.y * lmcoord.y;", weight);
        int wave = s.indexOf("vec3 waveOffsetWorld =", scale);
        int finish = s.indexOf("gl_Position += waveOffsetClip;", wave) + "gl_Position += waveOffsetClip;".length();
        String plants = s.substring(weight, scale).strip()
                .replace("float weight =", "weight =")
                .replace("} else if (iris_Entity.x == 10018.0f) {\n\t\t\t\tweight = 0.3f;\n\t\t\t", "");
        // Preserve Iris's original matrix product, including its reverse-Z transform.
        String movement = """
                float weight = 0.3f;
                if (iris_Entity.x != 10018.0f) {
                    %s
                }
                weight *= lmcoord.y * lmcoord.y;
                if (weight != 0.0f) {
                    %s
                }""".formatted(plants, s.substring(wave, finish));
        String result = (s.substring(0, weight) + movement + s.substring(finish))
                .replace("bool isFoliageEntity = (", "bool siLeaves = iris_Entity.x == 10018.0f;\n"
                        + "bool isFoliageEntity = (siLeaves || ")
                .replace(" || iris_Entity.x == 10018.0f || ", " || ")
                .replace("if (iris_Entity.x != 10018.0f)", "if (!siLeaves)");
        // At and beyond the held light radius handDistance clamps to zero.
        // The block light is nonnegative, and the final clamp remains in place.
        return result.replace("vec3 handLight =", "if (handDistance != 0.0f) {\n\t\tvec3 handLight =")
                .replace("candleColor = max(candleColor, handLight);", "candleColor = max(candleColor, handLight);\n\t\t}");
    }

    private static String terrain(String s, boolean cutout) {
        // These exact programs specify shadowtex0Mipmap, shadowtex1Mipmap
        // and shadowColor0Mipmap = false. The four shadow taps and the
        // comparison samplers stay intact. Explicit level zero is safe after
        // a divergent discard, without eight per-fragment derivatives.
        int first = s.indexOf("shadow_detector_a = vec4(texture(");
        int last = s.indexOf("shadow_detector_a = (shadow_detector_a", first);
        String taps = s.substring(first, last).replace("texture(", "textureLod(")
                .replace("the_shadow_pos.z - z_bias))).r", "the_shadow_pos.z - z_bias), 0.0f)).r")
                .replace(" offset);", " offset, 0.0f);")
                .replace(" offset2);", " offset2, 0.0f);");
        s = s.substring(0, first) + taps + s.substring(last);
        if (cutout) {
            // Only RGB changes from the tinted atlas sample to the final clamp.
            // Move fog before the discard so both implicit samples have intact quads.
            int fog = s.indexOf("vec3 fog_texture;");
            int useFog = s.indexOf("if (iris_frameData.isEyeInWater == 0)", fog);
            String sample = s.substring(fog, useFog).replace(
                    "if (iris_frameData.darknessFactor > 0.01f)",
                    "if (iris_frameData.isEyeInWater != 0 || iris_frameData.darknessFactor > 0.01f)");
            s = s.substring(0, fog) + s.substring(useFog);
            int alpha = s.indexOf("if (!(iris_FragData0.a > iris_draw_iris_currentAlphaTest))");
            int end = s.indexOf('}', alpha) + 1;
            String test = s.substring(alpha, end).replace("iris_FragData0.a", "clamp(blockColor.a, 0.0f, 1.0f)");
            String luma = "float block_luma = luma(blockColor.rgb);";
            s = (s.substring(0, alpha) + s.substring(end)).replace(luma, sample + test + "\n" + luma);
        }
        // pow(0, positive) is zero. Keep the original path for all other
        // exponents, including the material-dependent gloss power.
        String gloss = "return clamp(mix(0.0f, 1.0f, pow(clamp(astroAlignment";
        s = s.replace(gloss, "if (astroAlignment <= 0.5f && glossPower > 0.0f) return 0.0f;\n" + gloss);
        // The glossy component can light faces with zero direct strength.
        // Test BOTH terms, after materialGloss, before bypassing any tap.
        int shadows = s.indexOf("vec3 shadow_real_pos = shadowPos;");
        int surface = s.indexOf("float final_gloss_power", shadows);
        int light = s.indexOf("vec3 realLight =", surface);
        return s.substring(0, shadows) + s.substring(surface, light) + """
                vec3 shadowValue = vec3(1.0f);
                if (shadowDiffuse != 1.0f && (directLightStrength != 0.0f || material != 0.0f)) {
                    shadowValue = get_colored_shadow(shadowPos, dither);
                    shadowValue = mix(shadowValue, vec3(1.0f), shadowDiffuse);
                }
                """ + s.substring(light);
    }

    private static String rays(String s) {
        // Evaluate the original intensity, including the exponent, before the
        // four depth taps. Never branch around implicit derivatives on a lane-
        // varying condition. Keep the original sampler path for mip chains.
        int start = s.indexOf("float ssGodrays(");
        int main = s.indexOf("void main()", start);
        String original = s.substring(start, main);
        String depth = "sampler2D(iris_heap_sampler2D[depthtex1], iris_heapSamplers[1u])";
        String single = original.replace("float ssGodrays(", "float siSingleLevelRays(")
                .replace("texture(" + depth + ", dither2d)", "textureLod(" + depth + ", dither2d, 0.0f)");
        String call = """
                float volumetricLight = 0.0f;
                if (textureQueryLevels(%s) != 1) {
                    volumetricLight = ssGodrays(dither);
                } else if (volumetricIntensity != 0.0f && iris_frameData.rainStrength != 1.0f) {
                    volumetricLight = siSingleLevelRays(dither);
                }
                """.formatted(depth);
        String mix = "blockColor.rgb = mix(blockColor.rgb, volumetricLightColor";
        return s.substring(0, main) + single + s.substring(main)
                .replace("float volumetricLight = ssGodrays(dither);", "")
                .replace(mix, call + mix);
    }
}
