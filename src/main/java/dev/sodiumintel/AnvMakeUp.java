package dev.sodiumintel;

import static dev.sodiumintel.DriverPlan.Feature.*;

/** Iris 1.12.3, MakeUp 9.6b Low, balanced and shadowless_low + SHADOW_CASTING. Only exact transformed sources. */
public final class AnvMakeUp {
    private AnvMakeUp() {}

    private static final String TERRAIN = "fbdecfc7c759711bebe53efbfbb35412ae34e685dbac0d3c82269475909bf11b";
    private static final String CUTOUT = "4462fa98c1ad8264a91f9bb28f4a0e7c3a650b282849264133f9923e084e87c0";
    private static final String LOW_CUTOUT = "8196efc4ebf2fd0f347811d624a89bec18b6864d172151ea073015512ac309fc";
    private static final String BALANCED_CUTOUT = "c13bc5c2d2ecb9ef8481c2fbc40971f37ea4f46004fdacd857f0ff25f88b48df";
    private static final String SHADOW_CUTOUT = "7aae7a6a7d6096d60106a605aa80bcd01ff211104e85d89a379c2e85c8210b35";
    private static final String SHADOW_SOLID = "542db0627352f0668c83d60b6999f6c9251a74fd51d0e96377148ca902ad693c";

    private static String hash(String source) {
        return MakeUpShaderPolicy.hash(source.replace("\r\n", "\n"));
    }

    public static boolean isCutout(String source) {
        return source.contains("float get_shadow(") && CUTOUT.equals(hash(source));
    }

    public static boolean isShadow(String source) {
        if (!source.contains("is_noshadow")) return false;
        String id = hash(source);
        return SHADOW_CUTOUT.equals(id) || SHADOW_SOLID.equals(id);
    }

    public static String optimize(String source, boolean depthOnly) {
        if (source.contains("waveOffsetClip") && TERRAIN.equals(hash(source))) {
            // Preserve the exact offset and projected position for nonzero weights.
            String glsl = source.replace("\r\n", "\n");
            String fade = IntelHardware.allows(WIND_PAUSE) && WindPausePolicy.isEnabled()
                    ? WindPausePolicy.glslFadeDeclarations("length(viewPosition.xyz)") + "\nweight *= siWindFade;\n" : "";
            IntelCompanion.LOGGER.info("ANV MakeUp LightWind applied (9.6b custom terrain, fade={})", !fade.isEmpty());
            return glsl.replace("vec3 waveOffsetWorld =", fade + "if (weight != 0.0f) {\nvec3 waveOffsetWorld =")
                    .replace("gl_Position += waveOffsetClip;", "gl_Position += waveOffsetClip;\n}");
        }
        if (depthOnly && isShadow(source)) {
            String glsl = source.replace("\r\n", "\n");
            int start = glsl.indexOf("vec4 blockColor = texture(");
            IntelCompanion.LOGGER.info("ANV MakeUp shadow depth-only applied (cutout={})", glsl.contains("iris_FragData0.a"));
            // Keep the pack's is_noshadow discard, alpha threshold, push constants and varying layout.
            return glsl.substring(0, start).replace("layout(location = 0) out vec4 iris_FragData0;", "")
                    + (glsl.contains("iris_FragData0.a")
                    ? "if (!(texture(iris_draw_sampler2D[tex], texcoord).a > iris_draw_iris_currentAlphaTest)) discard;\n" : "")
                    + "}\n";
        }
        return source;
    }

    public static String staticWind(String source) {
        if (!source.contains("waveOffsetClip") || !TERRAIN.equals(hash(source))) return null;
        String glsl = source.replace("\r\n", "\n");
        int start = glsl.indexOf("if (isFoliageEntity) {");
        int end = glsl.indexOf("float isFakeEmmisor =", start);
        return glsl.substring(0, start) + "if (isFoliageEntity) isFoliage = 0.4f;\n" + glsl.substring(end);
    }

    /**
     * These exact cutout shaders never modify alpha between the atlas read and clamp.
     * Keep the implicit atlas gradients before divergence. Both shadowtex1 and the screen-sized
     * gaux4 use level zero in this pack, so no derivatives are needed after the discard.
     */
    public static String terrain(String source) {
        // Leave the solid pipeline untouched. Only the cutout can reject work early.
        if (!source.contains("float get_shadow(") || !source.contains("iris_FragData0.a >")) return source;
        String glsl = source.replace("\r\n", "\n");
        String fingerprint = MakeUpShaderPolicy.hash(glsl);
        // Low has TAA, gloss and different sampler indices. Only the early rejection and
        // fog scheduling are shared. The custom depth prepass remains separately gated.
        if (!CUTOUT.equals(fingerprint) && !LOW_CUTOUT.equals(fingerprint)
                && !BALANCED_CUTOUT.equals(fingerprint)) return source;
        int start = glsl.indexOf("if (!(iris_FragData0.a > iris_draw_iris_currentAlphaTest))");
        int end = glsl.indexOf('}', start) + 1;
        String alpha = glsl.substring(start, end).replace("iris_FragData0.a", "clamp(blockColor.a, 0.0f, 1.0f)");
        String atlas = "vec4 blockColor = texture(iris_draw_sampler2D[tex], texcoord) * tintColor;";
        glsl = (glsl.substring(0, start) + glsl.substring(end)).replace(atlas, atlas + "\n\t" + alpha);
        // Keep the original uniform darkness test. Issue the independent fog lookup
        // before the shadow math and keep all four PCF taps on one path.
        int fog = glsl.indexOf("vec3 fog_texture;");
        int afterFog = glsl.indexOf("if (iris_frameData.isEyeInWater == 0)", fog);
        int lighting = glsl.indexOf("vec3 shadow_real_pos = shadowPos;");
        glsl = glsl.substring(0, lighting) + glsl.substring(fog, afterFog)
                + glsl.substring(lighting, fog) + glsl.substring(afterFog);
        return glsl.replace("texture(sampler2DShadow(", "textureLod(sampler2DShadow(")
                .replace("the_shadow_pos.z - z_bias))).r", "the_shadow_pos.z - z_bias), 0.0f)).r")
                .replace("fog_texture = texture(", "fog_texture = textureLod(")
                .replace("iris_frameData.pixelSizeY)).rgb;", "iris_frameData.pixelSizeY), 0.0f).rgb;");
    }

    public static String prepass(String source) {
        if (!isCutout(source)) return null;
        // The locations are 5/6 here, not Medium's 7/8. Retain Iris's entire interface.
        return source.substring(0, source.indexOf("void main() {"))
                .replace("layout(location = 0) out vec4 iris_FragData0;", "") + """
                void main() {
                    float alpha = texture(iris_draw_sampler2D[tex], texcoord).a * tintColor.a;
                    if (!(clamp(alpha, 0.0f, 1.0f) > iris_draw_iris_currentAlphaTest)) discard;
                }
                """;
    }
}
