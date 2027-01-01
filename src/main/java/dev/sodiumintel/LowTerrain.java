package dev.sodiumintel;

/** Exact MakeUp 9.6b Low terrain programs after Iris transformation. */
public final class LowTerrain {
    private LowTerrain() {}
    public static String optimize(String source) {
        String s = source.replace("\r\n", "\n");
        return switch (MakeUpShaderPolicy.hash(s)) {
            case "18fbc0abc87cf704d2dff112fc78dacf83f2f0eee688587d30b1f7e5019eef8b" -> vertex(s);
            case "8196efc4ebf2fd0f347811d624a89bec18b6864d172151ea073015512ac309fc" -> light(AnvMakeUp.terrain(s));
            case "ee0155c1f67e1586eba911a643a541f1ca0914811a3d3190b1656ebb0cdb1fbf" -> light(s
                .replace("texture(sampler2DShadow(", "textureLod(sampler2DShadow(")
                .replace("the_shadow_pos.z - z_bias))).r", "the_shadow_pos.z - z_bias), 0.0f)).r"));
            default -> source;
        };
    }

    private static String vertex(String s) {
        return s.replace("vec3 waveOffsetWorld =", "if (weight != 0.0f) {\nvec3 waveOffsetWorld =")
                .replace("gl_Position += waveOffsetClip;", "gl_Position += waveOffsetClip;\n}")
                .replace("zenithSkyColor = rgbToXyz(ZenithSkyColorRGB);", "")
                .replace("float diffuse = length(shadow_diffuse_aux);\n\tfloat diffuse2 = diffuse * diffuse;",
                         "float diffuse2 = dot(shadow_diffuse_aux, shadow_diffuse_aux);");
    }

    // The second PCF axis is the first rotated by a quarter turn. Keep both radii.
    private static String light(String s) {
        return s.replace("((directLightColor * directLightStrength) + (directLightColor * material))",
                         "(directLightColor * (directLightStrength + material))")
                .replace("float dither_2 = dither + 1.5707963267948966f;", "vec2 siRot = vec2(cos(dither), sin(dither));")
                .replace("(vec2(cos(dither), sin(dither)) * current_radius", "(siRot * current_radius")
                .replace("vec2(cos(dither_2), sin(dither_2))", "vec2(-siRot.y, siRot.x)");
    }
}
