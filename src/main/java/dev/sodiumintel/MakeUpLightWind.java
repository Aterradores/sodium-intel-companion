package dev.sodiumintel;

/**
 * MakeUp 9.6b medium, after Iris has finished its Vulkan transformation.
 * This runs on shader compilation, never on a draw or a frame. A full SHA-256
 * covers uniforms, samplers, the alpha test and every caller. No partial match.
 */
public final class MakeUpLightWind {
    public enum Stage { LOW, LOW_CUTOUT, LOW_SOLID, FOLIAGE, CUTOUT, SOLID, SUN_RAYS, SHADOW_VERT, SHADOW_CUTOUT, SHADOW_SOLID }

    private static final String LOW_RAYS = "687821cc57f09d7eb65b969bba16d69176623c8286d1c8b64ddb8e9f46ee8ce9";
    private static final String BALANCED_RAYS = "11c6e8a7eaceba885498e61e199bcbac7245f58e4debe447427d34b236f3eee8";
    private static final String MEDIUM_RAYS = "fe2ec3bb243acfe05b97a2dd2344f2b4f954f2e6c6d38badd66a0ca3ee38818d";

    private MakeUpLightWind() {}

    public static boolean candidate(String source) {
        return source.contains("waveOffsetClip") || source.contains("ssGodrays(")
                || (source.contains("get_colored_shadow(") && source.contains("vec2 u_TexCoordShrink;"))
                || (source.contains("frogAdjust") && source.contains("u_TexCoordShrink") && source.contains("gaux4"))
                || (source.contains("is_noshadow") && source.contains("is_water") && source.contains("u_TexCoordShrink"));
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
            case MEDIUM_RAYS -> Stage.SUN_RAYS;
            case "a5bbfbcd42f6997a678fa472ff95261282d8fbf7f5087cb9351e30c75241f659",
                 "98f635d7a66de4680e8c79f868a43de7fb776fede2196ce6adbbce046e7ef350" -> Stage.LOW;
            case "9cfb4692a7ec2323f803fa01c6abcce3b0969c2deab887b7e95f7febc3e07a11" -> Stage.LOW_CUTOUT;
            case "67eda846b887316855f35a0a401efcb84a24e92bf2643478b1b21c1c592e7ec5" -> Stage.LOW_SOLID;
            case "f25cd585e08ce56ff8a46b9bb8bd29d85d7df610dba61aa8e0fae4f92c3a0d66" -> Stage.SHADOW_VERT;
            case "137bcfa045c04ce5fc006d011b4e17643579f23b2df1ebfa084aac9b6da4984b" -> Stage.SHADOW_CUTOUT;
            case "957d2de6d71fffae9f7a49f5f8f390733b12503c08222e4e1df607d27b50dde2" -> Stage.SHADOW_SOLID;
            default -> null;
        };
    }

    public static String optimize(String source, boolean enabled, boolean compatibleDriver) {
        return optimize(source, enabled, compatibleDriver, false);
    }

    public static String optimize(String source, boolean enabled, boolean compatibleDriver, boolean depthOnlyShadow) {
        if (!enabled || !compatibleDriver) return source;
        Stage stage = identify(source);
        if (stage == null) return source;
        String glsl = source.replace("\r\n", "\n");
        return switch (stage) {
            case LOW -> low(glsl);
            case LOW_CUTOUT -> lowTerrainFrag(glsl, true);
            case LOW_SOLID -> lowTerrainFrag(glsl, false);
            case FOLIAGE -> foliage(glsl);
            case CUTOUT, SOLID -> terrain(glsl, stage == Stage.CUTOUT);
            case SUN_RAYS -> rays(glsl);
            case SHADOW_VERT -> shadowVert(glsl);
            case SHADOW_CUTOUT -> shadowFrag(glsl, true, depthOnlyShadow);
            case SHADOW_SOLID -> shadowFrag(glsl, false, depthOnlyShadow);
        };
    }

    /**
     * Exact 4-tap variant of MakeUp 9.6b Medium {@code CUTOUT} / {@code SOLID} used only on frames
     * where {@link ShadowPassPolicy#shadowTex0Equals1()} proves {@code shadowtex0} and
     * {@code shadowtex1} are bit-for-bit identical. When {@code shadowtex1 == shadowtex0}, every
     * sample satisfies {@code shadow_black_k == shadow_detector_k} and {@code shadow_color_k = vec3(k)},
     * so {@code mix(avg_color, vec3(1.0), avg_detector)} equals {@code vec3(mix(avg, 1.0, avg))}
     * without the four {@code shadowtex1} fetches, four {@code shadowcolor0} branches, or live
     * shadow color registers.
     */
    public static String terrainNoTranslucentShadow(String source, boolean enabled, boolean compatibleDriver) {
        if (!enabled || !compatibleDriver) return null;
        Stage stage = identify(source);
        if (stage != Stage.CUTOUT && stage != Stage.SOLID) return null;
        String base = terrain(source.replace("\r\n", "\n"), stage == Stage.CUTOUT);
        int fnStart = base.indexOf("vec3 get_colored_shadow(vec3 the_shadow_pos, float dither) {");
        if (fnStart < 0) return null;
        int fnEnd = base.indexOf("\n}\n", fnStart);
        if (fnEnd < 0) return null;
        String fastFn = """
                vec3 get_colored_shadow(vec3 the_shadow_pos, float dither) {
                \tfloat current_radius = dither;
                \tdither *= 6.283185307179586f;
                \tvec2 siSinCos = vec2(cos(dither), sin(dither));
                \tfloat siInvRes = 2.0f / shadowMapResolution;
                \tvec2 offset = siSinCos * (current_radius * siInvRes);
                \tvec2 offset2 = vec2(-siSinCos.y, siSinCos.x) * ((1.0f - current_radius) * siInvRes);
                \tfloat z_bias = dither * 2.0E-5f;
                \tfloat s = textureLod(sampler2DShadow(iris_heap_sampler2DShadow[shadowtex0], iris_heapShadowSamplers[4u]), vec3(the_shadow_pos.xy + offset, the_shadow_pos.z - z_bias), 0.0f)
                \t\t+ textureLod(sampler2DShadow(iris_heap_sampler2DShadow[shadowtex0], iris_heapShadowSamplers[4u]), vec3(the_shadow_pos.xy - offset, the_shadow_pos.z - z_bias), 0.0f)
                \t\t+ textureLod(sampler2DShadow(iris_heap_sampler2DShadow[shadowtex0], iris_heapShadowSamplers[4u]), vec3(the_shadow_pos.xy + offset2, the_shadow_pos.z - z_bias), 0.0f)
                \t\t+ textureLod(sampler2DShadow(iris_heap_sampler2DShadow[shadowtex0], iris_heapShadowSamplers[4u]), vec3(the_shadow_pos.xy - offset2, the_shadow_pos.z - z_bias), 0.0f);
                \ts *= 0.25f;
                \treturn vec3(mix(s, 1.0f, s));
                }""";
        return base.substring(0, fnStart) + fastFn + base.substring(fnEnd + 2);
    }

    /**
     * Adds {@code layout(early_fragment_tests) in;} to an {@code EQUAL}-depth CUTOUT shading
     * fragment shader (which runs with {@code depthWriteEnable = false} after the exact
     * alpha-test depth prepass). Forces hardware Early-Z/HiZ rejection of all occluded and
     * alpha-failed fragments before fragment-shader execution while keeping alpha discard for
     * coplanar safety.
     */
    public static String withEarlyFragmentTests(String glsl) {
        if (glsl == null || glsl.contains("early_fragment_tests")) return glsl;
        int nl = glsl.indexOf('\n');
        if (nl < 0) return glsl;
        return glsl.substring(0, nl + 1) + "layout(early_fragment_tests) in;\n" + glsl.substring(nl + 1);
    }

    /**
     * Ultra-minimal depth-prepass vertex shader for MakeUp 9.6b Medium Sodium terrain ({@code e6d1f736...}).
     * Produces bit-for-bit identical {@code gl_Position} (including waving foliage wind, TAA offset,
     * and reverse-Z transform), {@code texcoord}, and {@code tintColor} while removing all 8 unused
     * lighting/shadow/fog output varyings, {@code decodeOct24}, {@code decode_diamond_tangent_with_sign},
     * {@code texelFetch(u_SectionTimeInfo)}, {@code inverse(mat3(u_ModelViewMatrix))}, {@code rgbToXyz},
     * and {@code get_shadow_pos}.
     */
    public static String foliageDepthPrepass(String source, boolean enabled, boolean compatibleDriver) {
        if (!enabled || !compatibleDriver) return null;
        String glsl = source.replace("\r\n", "\n");
        if (!"e6d1f736cdcfdbc196182881f6136953592f01bc8f42efd31a75e973da64a958".equals(MakeUpShaderPolicy.hash(glsl))) {
            return null;
        }
        String opt = foliage(glsl);
        int vertInitStart = opt.indexOf("void _vert_init() {");
        int vertInitEnd = opt.indexOf("\n}\n", vertInitStart);
        int depthMainStart = opt.indexOf("void iris_depthMain() {");
        int depthMainEnd = opt.indexOf("\n}\nvoid main()", depthMainStart);
        int taaEnd = opt.indexOf("gl_Position.xy += iris_frameData.taaOffset * gl_Position.w;", depthMainStart);
        if (vertInitStart < 0 || vertInitEnd < 0 || depthMainStart < 0 || depthMainEnd < 0 || taaEnd < 0) {
            return null;
        }
        String slimVertInit = """
                void _vert_init() {
                \t_vert_position = ((_deinterleave_u20x3(a_Position) * VERTEX_SCALE) + VERTEX_OFFSET);
                \t_vert_tex_diffuse_coord = _get_texcoord();
                \t_vert_tex_diffuse_coord_bias = _get_texcoord_bias();
                \t_vert_tex_light_coord = vec2(a_LightAndData.xy);
                \t_vert_color = a_Color;
                \t_draw_id = a_LightAndData[3];
                }""";
        String prepassBody = opt.substring(depthMainStart, taaEnd + "gl_Position.xy += iris_frameData.taaOffset * gl_Position.w;".length());
        // Remove unused locals and move viewPosition/position into waving-foliage branch
        prepassBody = prepassBody
                .replace("\tiris_FogFragCoord = 0.0f;\n", "")
                .replace("\tvec2 eyeBrightSmoothFloat = vec2(iris_frameData.eyeBrightnessSmooth);\n", "")
                .replace("\tvec3 zenithSkyColor;\n", "")
                .replace("\tfloat visibleSky = 0.0f;\n", "")
                .replace("\tisFoliage = 0.0f;\n", "")
                .replace("\t\tisFoliage = 0.4f;\n", "")
                .replace(
                        "\tvec4 viewPosition = u_ModelViewMatrix * getVertexPosition();\n"
                        + "\tvec4 position = iris_frameData.gbufferModelViewInverse * viewPosition;\n"
                        + "\tif (isFoliageEntity) {\n"
                        + "\t\tif (iris_Entity.x != 10032.0f) {\n",
                        "\tif (isFoliageEntity) {\n"
                        + "\t\tif (iris_Entity.x != 10032.0f) {\n"
                        + "\t\t\tvec4 viewPosition = u_ModelViewMatrix * getVertexPosition();\n"
                        + "\t\t\tvec4 position = iris_frameData.gbufferModelViewInverse * viewPosition;\n")
                .replace("\tfloat isFakeEmmisor = float(iris_Entity.x == 10213.0f);\n", "");
        String rebuilt = opt.substring(0, vertInitStart)
                + slimVertInit
                + opt.substring(vertInitEnd + 2, depthMainStart)
                + prepassBody
                + "\n\ttintColor = _vert_color;\n}"
                + opt.substring(depthMainEnd + 2);
        // Strip the 8 unused output varying declarations (keep only location 7 texcoord and location 8 tintColor)
        return rebuilt
                .replace("layout(location = 3, component = 1) out float iris_FogFragCoord;\n", "")
                .replace("layout(location = 1, component = 3) out float frogAdjust;\n", "")
                .replace("layout(location = 1, component = 0) out vec3 directLightColor;\n", "")
                .replace("layout(location = 0, component = 0) out vec3 candleColor;\n", "")
                .replace("layout(location = 0, component = 3) out float directLightStrength;\n", "")
                .replace("layout(location = 5, component = 0) out vec3 omniLight;\n", "")
                .replace("layout(location = 3, component = 2) out float isEndPortal;\n", "")
                .replace("layout(location = 6, component = 0) out vec3 shadowPos;\n", "")
                .replace("layout(location = 4, component = 3) out float shadowDiffuse;\n", "")
                .replace("layout(location = 2, component = 0) out vec3 flatNormal;\n", "")
                .replace("layout(location = 9, component = 0) out vec3 viewPositionNormalized;\n", "")
                .replace("layout(location = 4, component = 0) out vec2 lmcoordAlt;\n", "")
                .replace("layout(location = 2, component = 3) out float glossFactor;\n", "")
                .replace("layout(location = 3, component = 0) out float glossPower;\n", "")
                .replace("layout(location = 3, component = 3) out float lumaFactor;\n", "")
                .replace("layout(location = 4, component = 2) out float lumaPower;\n", "");
    }

    /**
     * Hardware wind-pause {@code STATIC} dead-zone vertex shader for MakeUp 9.6b Medium Sodium
     * terrain ({@code e6d1f736...}) and MakeUp 9.6b Shadowless Low Sodium terrain ({@code a5bbfbcd...}).
     * Removes all wind trigonometry ({@code wave_move}) and clip-space displacement while keeping
     * exact lighting, {@code isFoliage} classification, and {@code gl_Position} continuity with the
     * {@code WIND} smoothstep border.
     */
    public static String staticWindVert(String source, boolean enabled, boolean compatibleDriver) {
        if (!enabled || !compatibleDriver || !WindPausePolicy.isEnabled()) return null;
        String glsl = source.replace("\r\n", "\n");
        String h = MakeUpShaderPolicy.hash(glsl);
        if ("e6d1f736cdcfdbc196182881f6136953592f01bc8f42efd31a75e973da64a958".equals(h)) {
            String opt = foliage(glsl);
            int ifFoliage = opt.indexOf("\tif (isFoliageEntity) {");
            int afterFoliage = opt.indexOf("\tfloat isFakeEmmisor =", ifFoliage);
            if (ifFoliage < 0 || afterFoliage < 0) return null;
            return opt.substring(0, ifFoliage)
                    + "\tif (isFoliageEntity) {\n\t\tisFoliage = 0.4f;\n\t}\n"
                    + opt.substring(afterFoliage);
        }
        if ("a5bbfbcd42f6997a678fa472ff95261282d8fbf7f5087cb9351e30c75241f659".equals(h)) {
            String opt = low(glsl);
            int ifFoliage = opt.indexOf("\tif (isFoliageEntity) {");
            int afterFoliage = opt.indexOf("\tfloat isFakeEmmisor =", ifFoliage);
            if (ifFoliage < 0 || afterFoliage < 0) return null;
            return opt.substring(0, ifFoliage) + opt.substring(afterFoliage);
        }
        return null;
    }

    /**
     * Ultra-minimal {@code STATIC} dead-zone CUTOUT depth-prepass vertex shader for MakeUp 9.6b
     * Medium ({@code e6d1f736...}). Strips all wind trigonometry and matrix transforms while
     * producing bit-identical {@code gl_Position} to {@link #staticWindVert}.
     */
    public static String foliageDepthPrepassStatic(String source, boolean enabled, boolean compatibleDriver) {
        String base = foliageDepthPrepass(source, enabled, compatibleDriver);
        if (base == null || !WindPausePolicy.isEnabled()) return null;
        int ifFoliage = base.indexOf("\tif (isFoliageEntity) {");
        int taa = base.indexOf("\tgl_Position.xy += iris_frameData.taaOffset", ifFoliage);
        if (ifFoliage < 0 || taa < 0) return null;
        return base.substring(0, ifFoliage) + base.substring(taa);
    }

    /**
     * Exact depth-only alpha-test prepass fragment shader for MakeUp 9.6b Medium {@code CUTOUT}.
     * Uses the identical {@code iris_draw_sampler2D[0]}, {@code texcoord}, {@code tintColor.a},
     * clamp, and {@code iris_draw_iris_currentAlphaTest} threshold as the main fragment shader
     * while omitting all color outputs, shadow taps, fog fetches, and lighting ALU.
     */
    public static String cutoutDepthPrepass(String source, boolean enabled, boolean compatibleDriver) {
        if (!enabled || !compatibleDriver) return null;
        if (identify(source) != Stage.CUTOUT) return null;
        return """
                #version 450 core
                layout(set = 1, binding = 0) uniform sampler2D iris_draw_sampler2D[1];
                layout(push_constant, std430) uniform iris_Draw {
                \tivec2 iris_draw_atlasSize;
                \tint iris_draw_entityId;
                \tfloat iris_draw_iris_currentAlphaTest;
                \tint iris_draw_renderStage;
                \tvec3 iris_RegionOffset;
                \tint iris_CurrentTime;
                \tuint iris_RegionID;
                };
                layout(location = 7, component = 0) in vec2 texcoord;
                layout(location = 8, component = 0) in vec4 tintColor;
                void main() {
                \tif (!(clamp(texture(iris_draw_sampler2D[0u], texcoord).a * tintColor.a, 0.0f, 1.0f) > iris_draw_iris_currentAlphaTest)) {
                \t\tdiscard;
                \t}
                }
                """;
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
        boolean isSodiumMedium = "e6d1f736cdcfdbc196182881f6136953592f01bc8f42efd31a75e973da64a958"
                .equals(MakeUpShaderPolicy.hash(s));
        String fadeBlock = (isSodiumMedium && WindPausePolicy.isEnabled())
                ? "\t" + WindPausePolicy.glslFadeDeclarations("length(viewPosition.xyz)") + "\n\tweight *= siWindFade;\n"
                : "";
        String movement = """
                float weight = 0.3f;
                if (iris_Entity.x != 10018.0f) {
                    %s
                }
                weight *= lmcoord.y * lmcoord.y;
                %sif (weight != 0.0f) {
                    %s
                }""".formatted(plants, fadeBlock, s.substring(wave, finish));
        String result = (s.substring(0, weight) + movement + s.substring(finish))
                .replace("bool isFoliageEntity = (", "bool siLeaves = iris_Entity.x == 10018.0f;\n"
                        + "bool isFoliageEntity = (siLeaves || ")
                .replace(" || iris_Entity.x == 10018.0f || ", " || ")
                .replace("if (iris_Entity.x != 10018.0f)", "if (!siLeaves)");
        // At and beyond the held light radius handDistance clamps to zero.
        // The block light is nonnegative, and the final clamp remains in place.
        // For exact Sodium terrain FOLIAGE (e6d1f736...), irs_Tangent, mc_chunkFade (u_SectionTimeInfo texelFetch),
        // and local zenithSkyColor are provably unread anywhere in the shader.
        if (isSodiumMedium) {
            result = result
                    .replace("\tirs_Tangent = decode_diamond_tangent_with_sign(irs_Normal, (int(iris_Normal >> 24u)), (a_LightAndData.z & 1u) != 0u);\n", "")
                    .replace("\tint chunkId = int(_draw_id);\n"
                            + "\tint chunkFade = texelFetch(iris_draw_isamplerBuffer[u_SectionTimeInfo], int((iris_RegionID * 256u) + uint(chunkId))).r;\n"
                            + "\tfloat fade = clamp(float(iris_CurrentTime - chunkFade) * u_FadePeriodInv, 0.0f, 1.0f);\n"
                            + "\tmc_chunkFade = (chunkFade < 0) ? 1.0f : fade;\n", "")
                    .replace("\tzenithSkyColor = rgbToXyz(ZenithSkyColorRGB);\n", "");
        }
        return result.replace("vec3 handLight =", "if (handDistance != 0.0f) {\n\t\tvec3 handLight =")
                .replace("candleColor = max(candleColor, handLight);", "candleColor = max(candleColor, handLight);\n\t\t}")
                .replace("float diffuse = length(shadow_diffuse_aux);\n\tfloat diffuse2 = diffuse * diffuse;",
                        "float diffuse2 = dot(shadow_diffuse_aux, shadow_diffuse_aux);");
    }

    private static String terrain(String s, boolean cutout) {
        // These exact programs specify shadowtex0Mipmap, shadowtex1Mipmap
        // and shadowColor0Mipmap = false. The four shadow taps and the
        // comparison samplers stay intact. Explicit level zero is safe after
        // a divergent discard, without eight per-fragment derivatives.
        // Also collapse the orthogonal dither_2 = dither + pi/2 trig pair into (-sin, cos).
        s = s.replace(
                """
                \tfloat dither_2 = dither + 1.5707963267948966f;
                \tvec2 offset = (vec2(cos(dither), sin(dither)) * current_radius * 2.0f) / shadowMapResolution;
                \tvec2 offset2 = (vec2(cos(dither_2), sin(dither_2)) * (1.0f - current_radius) * 2.0f) / shadowMapResolution;""",
                """
                \tvec2 siSinCos = vec2(cos(dither), sin(dither));
                \tfloat siInvRes = 2.0f / shadowMapResolution;
                \tvec2 offset = siSinCos * (current_radius * siInvRes);
                \tvec2 offset2 = vec2(-siSinCos.y, siSinCos.x) * ((1.0f - current_radius) * siInvRes);""");
        int first = s.indexOf("shadow_detector_a = vec4(texture(");
        int last = s.indexOf("shadow_detector_a = (shadow_detector_a", first);
        String taps = s.substring(first, last).replace("texture(", "textureLod(")
                .replace("the_shadow_pos.z - z_bias))).r", "the_shadow_pos.z - z_bias), 0.0f)).r")
                .replace(" offset);", " offset, 0.0f);")
                .replace(" offset2);", " offset2, 0.0f);");
        s = s.substring(0, first) + taps + s.substring(last);

        // Defer dither evaluation into the shadow branch (only consumer) and move
        // early alpha-test discard ahead of fog and shading. In this exact MakeUp 9.6b
        // Medium program gaux4 (colortex7) has no mipmaps, so textureLod(..., 0.0f)
        // requires no implicit derivatives and skips the UMA read when underwater,
        // darkened, discarded, or frogAdjust == 0.
        String ditherLine = "\tfloat dither = shiftedDither13(vec4(gl_FragCoord.xy, 1.0f - gl_FragCoord.z, gl_FragCoord.w).xy);\n";
        s = s.replace(ditherLine, "");
        if (cutout) {
            int alpha = s.indexOf("if (!(iris_FragData0.a > iris_draw_iris_currentAlphaTest))");
            int end = s.indexOf('}', alpha) + 1;
            String test = s.substring(alpha, end).replace("iris_FragData0.a", "clamp(blockColor.a, 0.0f, 1.0f)");
            String colorInit = "vec4 blockColor = texture(iris_draw_sampler2D[tex], texcoord) * tintColor;";
            s = (s.substring(0, alpha) + s.substring(end))
                    .replace(colorInit, colorInit + "\n\t" + test);
        }
        String origFog = """
                \tvec3 fog_texture;
                \tif (iris_frameData.darknessFactor > 0.01f) {
                \t\tfog_texture = vec3(0.0f);
                \t} else {
                \t\tfog_texture = texture(sampler2D(iris_heap_sampler2D[gaux4], iris_heapSamplers[2u]), vec4(gl_FragCoord.xy, 1.0f - gl_FragCoord.z, gl_FragCoord.w).xy * vec2(iris_frameData.pixelSizeX, iris_frameData.pixelSizeY)).rgb;
                \t}
                \tif (iris_frameData.isEyeInWater == 0) {
                \t\tblockColor.rgb = mix(blockColor.rgb, fog_texture, frogAdjust);
                \t}""";
        String fastFog = """
                \tif (iris_frameData.isEyeInWater == 0 && frogAdjust != 0.0f) {
                \t\tvec3 fog_texture = iris_frameData.darknessFactor > 0.01f ? vec3(0.0f)
                \t\t\t: textureLod(sampler2D(iris_heap_sampler2D[gaux4], iris_heapSamplers[2u]), gl_FragCoord.xy * vec2(iris_frameData.pixelSizeX, iris_frameData.pixelSizeY), 0.0f).rgb;
                \t\tblockColor.rgb = mix(blockColor.rgb, fog_texture, frogAdjust);
                \t}""";
        s = s.replace(origFog, fastFog);

        // Reuse dot(astroLightPos, flatNormal) and reject back-lit faces before normalize/pow when glossPower > 0.
        String alignLine = "\tfloat astroAlignment = max(dot(normalize(reflectedVector), normalize(astroLightPos)), 0.0f) * step(1.0E-4f, dot(astroLightPos, flatNormal));";
        String fastAlign = """
                \tfloat siNdotL = dot(astroLightPos, flatNormal);
                \tif (glossPower > 0.0f && siNdotL < 1.0E-4f) return 0.0f;
                \tfloat astroAlignment = max(dot(normalize(reflectedVector), normalize(astroLightPos)), 0.0f) * step(1.0E-4f, siNdotL);""";
        s = s.replace(alignLine, fastAlign);
        String gloss = "return clamp(mix(0.0f, 1.0f, pow(clamp(astroAlignment";
        s = s.replace(gloss, "if (astroAlignment <= 0.5f && glossPower > 0.0f) return 0.0f;\n" + gloss);

        // Remove dead isEmissiveEntityLocal == 0 branch, specialize lumaPower == 2.0f (square instead of pow),
        // compute materialGloss once, and bypass shadow sampling when both directLightStrength and material are zero.
        s = s.replace("\tif (isEmissiveEntityLocal > 0.5f) {\n\t\tfinalCandleColor *= block_luma * 1.5f;\n\t}\n", "");
        int shadows = s.indexOf("vec3 shadow_real_pos = shadowPos;");
        int light = s.indexOf("vec3 realLight =", shadows);
        String fastSurfaceAndShadow = """
                float final_gloss_power = glossPower;
                \tblock_luma *= lumaFactor;
                \tif (lumaPower < 0.0f) {
                \t\tfinal_gloss_power -= (block_luma * 73.334f);
                \t} else {
                \t\tblock_luma = (lumaPower == 2.0f) ? (block_luma * block_luma) : pow(block_luma, lumaPower);
                \t}
                \tfloat material = materialGloss(reflect(viewPositionNormalized, flatNormal), lmcoordAlt, final_gloss_power, flatNormal) * glossFactor * block_luma;
                \tvec3 shadowValue = vec3(1.0f);
                \tif (shadowDiffuse != 1.0f && (directLightStrength != 0.0f || material != 0.0f)) {
                \t\tfloat dither = shiftedDither13(gl_FragCoord.xy);
                \t\tshadowValue = get_colored_shadow(shadowPos, dither);
                \t\tshadowValue = mix(shadowValue, vec3(1.0f), shadowDiffuse);
                \t}
                \t""";
        return s.substring(0, shadows) + fastSurfaceAndShadow + s.substring(light);
    }

    // Exact SHA-256-gated MakeUp 9.6b Sodium shadow vertex shader.
    // Eliminates four redundant mat4*vec4 products (shadowProjection * shadowModelView *
    // shadowModelViewInverse * shadowProjectionInverse == I) and clips whole non-casting
    // water/fire quads (per-block uniform iris_Entity.x) before rasterization.
    private static String shadowVert(String s) {
        String orig = """
                \tvec4 position = iris_frameData.shadowModelViewInverse * iris_frameData.shadowProjectionInverse * (iris_toMinusOneToOne(u_ProjectionMatrix) * u_ModelViewMatrix) * getVertexPosition();
                \tgl_Position = iris_frameData.shadowProjection * iris_frameData.shadowModelView * position;
                \tfloat dist = length(gl_Position.xy);
                \tfloat distortFactor = dist * 0.83f + (1.0f - 0.83f);
                \tgl_Position.xy *= 1.0f / distortFactor;
                \tgl_Position.z = gl_Position.z * 0.2f;
                \tis_noshadow = 0.0f;
                \tif (iris_Entity.x == 10214.0f || iris_Entity.x == 10213.0f) {
                \t\tis_noshadow = 1.0f;
                \t}
                \tis_water = 0.0f;
                \tif (iris_Entity.x == 10008.0f) {
                \t\tis_water = 1.0f;
                \t}""";
        if (!s.contains(orig)) return s;
        String fast = """
                \tis_noshadow = (iris_Entity.x == 10214.0f || iris_Entity.x == 10213.0f) ? 1.0f : 0.0f;
                \tis_water = (iris_Entity.x == 10008.0f) ? 1.0f : 0.0f;
                \tif (is_water > 0.5f || is_noshadow > 0.5f) {
                \t\tgl_Position = vec4(2.0f, 2.0f, 2.0f, 1.0f);
                \t\treturn;
                \t}
                \tgl_Position = (iris_toMinusOneToOne(u_ProjectionMatrix) * u_ModelViewMatrix) * getVertexPosition();
                \tfloat dist = length(gl_Position.xy);
                \tfloat distortFactor = dist * 0.83f + (1.0f - 0.83f);
                \tgl_Position.xy *= 1.0f / distortFactor;
                \tgl_Position.z = gl_Position.z * 0.2f;""";
        return s.replace(orig, fast);
    }

    // Exact SHA-256-gated MakeUp 9.6b Sodium shadow fragment shaders paired with shadowVert.
    // Non-casting water/fire quads are already vertex-clipped in shadowVert, so shadow solid
    // becomes discard-free (enabling hardware early-Z/HiZ depth writes) and shadow cutout
    // avoids per-fragment varying discard checks before the atlas sample.
    // When depthOnly is proven safe by ShadowPassPolicy (BlendModeOverride.OFF and no direct
    // shadowcolor0 readers outside translucent-only colored shadow), opaque/cutout color writes
    // and the dead solid atlas fetch are omitted while VulkanGraphicsPipeline sets colorWriteMask=0.
    private static String shadowFrag(String s, boolean cutout, boolean depthOnly) {
        String prefix = """
                \tif (is_water > 0.98f) discard;
                \tif (is_noshadow > 0.98f) {
                \t\tdiscard;
                \t}
                """;
        if (!s.contains(prefix)) return s;
        String result = s.replace(prefix, "");
        if (depthOnly) {
            if (!cutout) {
                return result.replace(
                        "\tvec4 blockColor = texture(iris_draw_sampler2D[tex], texcoord);\n"
                        + "\tiris_FragData0 = blockColor;",
                        "");
            }
            return result.replace(
                    "\tvec4 blockColor = texture(iris_draw_sampler2D[tex], texcoord);\n"
                    + "\tiris_FragData0 = blockColor;\n"
                    + "\tif (!(iris_FragData0.a > iris_draw_iris_currentAlphaTest)) {\n"
                    + "\t\tdiscard;\n"
                    + "\t}",
                    "\tif (!(texture(iris_draw_sampler2D[tex], texcoord).a > iris_draw_iris_currentAlphaTest)) {\n"
                    + "\t\tdiscard;\n"
                    + "\t}");
        }
        if (cutout) {
            result = result.replace(
                    "\tvec4 blockColor = texture(iris_draw_sampler2D[tex], texcoord);\n"
                    + "\tiris_FragData0 = blockColor;\n"
                    + "\tif (!(iris_FragData0.a > iris_draw_iris_currentAlphaTest)) {\n"
                    + "\t\tdiscard;\n"
                    + "\t}",
                    "\tvec4 blockColor = texture(iris_draw_sampler2D[tex], texcoord);\n"
                    + "\tif (!(blockColor.a > iris_draw_iris_currentAlphaTest)) {\n"
                    + "\t\tdiscard;\n"
                    + "\t}\n"
                    + "\tiris_FragData0 = blockColor;");
        }
        return result;
    }

    /** Independent of the wind and shadow variants. Match the entire Iris program. */
    public static String optimizeAnvRays(String source) {
        if (!source.contains("float ssGodrays(")) return source;
        String glsl = source.replace("\r\n", "\n");
        return switch (MakeUpShaderPolicy.hash(glsl)) {
            case LOW_RAYS, BALANCED_RAYS, MEDIUM_RAYS -> rays(glsl);
            default -> source;
        };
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

    // Full SHA-256 gates above. Preserve the arithmetic of both transforms, including zero-weight
    // waves, all six entity cases, branch exceptions, rain, lighting and reverse-Z.
    // Also sink unused view/world position transforms into the waving-foliage branch, remove
    // dead zenithSkyColor conversion, and guard zero-distance hand light.
    private static String low(String s) {
        final int start = s.indexOf("gl_Position = (iris_undoRevZ(");
        final int end = s.indexOf(s.contains(" * getVertexPosition();") ? " * getVertexPosition();" : " * vec4(iris_Position, 1.0f);", start);
        final int weight = s.indexOf("float weight = float(");
        final int scale = s.indexOf("weight *= lmcoord.y * lmcoord.y;", weight);
        final int viewPosStart = s.indexOf("vec4 viewPosition = ");
        final int ifFoliageStart = s.indexOf("if (isFoliageEntity) {", viewPosStart);
        final int worldposStart = s.indexOf("vec3 worldpos = position.xyz + iris_frameData.cameraPosition;", ifFoliageStart);
        if (start < 0 || end < 0 || weight < 0 || scale < 0 || viewPosStart < 0 || ifFoliageStart < 0 || worldposStart < 0) {
            return s;
        }
        String matrix = s.substring(start + "gl_Position = ".length(), end);
        if (!s.contains("vec4 waveOffsetClip = " + matrix + " * vec4(waveOffsetWorld, 0.0f);")) return s;
        String posBlock = s.substring(viewPosStart, ifFoliageStart).strip();
        String other = s.substring(weight, scale).strip().replace("float weight =", "weight =")
                .replace("} else if (iris_Entity.x == 10018.0f) {\n\t\t\t\tweight = 0.3f;\n\t\t\t", "");
        String glsl = s.substring(0, viewPosStart)
                + s.substring(ifFoliageStart, worldposStart)
                + posBlock + "\n\t\t\t"
                + s.substring(worldposStart, weight)
                + "float weight = 0.3f;\n\t\t\tif (!siLeaves) {\n" + other + "\n\t\t\t}\n\t\t\t"
                + s.substring(scale);
        String result = glsl.replace("bool isFoliageEntity = (", "bool siLeaves = iris_Entity.x == 10018.0f;\n\tbool isFoliageEntity = (siLeaves || ")
                .replace(" || iris_Entity.x == 10018.0f || ", " || ")
                .replace("if (iris_Entity.x != 10018.0f)", "if (!siLeaves)")
                .replace("gl_Position = " + matrix + " * ", "mat4 siClipMatrix = " + matrix + ";\n\tgl_Position = siClipMatrix * ")
                .replace("vec4 waveOffsetClip = " + matrix + " * ", "vec4 waveOffsetClip = siClipMatrix * ")
                .replace("\tzenithSkyColor = rgbToXyz(ZenithSkyColorRGB);\n", "")
                .replace("vec3 handLight =", "if (handDistance != 0.0f) {\n\t\tvec3 handLight =")
                .replace("candleColor = max(candleColor, handLight);", "candleColor = max(candleColor, handLight);\n\t\t}");
        if ("a5bbfbcd42f6997a678fa472ff95261282d8fbf7f5087cb9351e30c75241f659".equals(MakeUpShaderPolicy.hash(s))) {
            result = result
                    .replace("\tirs_Tangent = decode_diamond_tangent_with_sign(irs_Normal, (int(iris_Normal >> 24u)), (a_LightAndData.z & 1u) != 0u);\n", "")
                    .replace("\tint chunkId = int(_draw_id);\n"
                            + "\tint chunkFade = texelFetch(iris_draw_isamplerBuffer[u_SectionTimeInfo], int((iris_RegionID * 256u) + uint(chunkId))).r;\n"
                            + "\tfloat fade = clamp(float(iris_CurrentTime - chunkFade) * u_FadePeriodInv, 0.0f, 1.0f);\n"
                            + "\tmc_chunkFade = (chunkFade < 0) ? 1.0f : fade;\n", "");
            if (WindPausePolicy.isEnabled()) {
                String origWave = "weight *= lmcoord.y * lmcoord.y;\n"
                        + "\t\t\tvec3 waveOffsetWorld = wave_move(worldpos.xzy) * weight * (0.03f + (iris_frameData.rainStrength * 0.05f));\n"
                        + "\t\t\tvec4 waveOffsetClip = siClipMatrix * vec4(waveOffsetWorld, 0.0f);\n"
                        + "\t\t\tgl_Position += waveOffsetClip;";
                String fadedWave = "weight *= lmcoord.y * lmcoord.y;\n"
                        + "\t\t\t" + WindPausePolicy.glslFadeDeclarations("length(viewPosition.xyz)") + "\n"
                        + "\t\t\tweight *= siWindFade;\n"
                        + "\t\t\tif (weight != 0.0f) {\n"
                        + "\t\t\t\tvec3 waveOffsetWorld = wave_move(worldpos.xzy) * weight * (0.03f + (iris_frameData.rainStrength * 0.05f));\n"
                        + "\t\t\t\tvec4 waveOffsetClip = siClipMatrix * vec4(waveOffsetWorld, 0.0f);\n"
                        + "\t\t\t\tgl_Position += waveOffsetClip;\n"
                        + "\t\t\t}";
                result = result.replace(origWave, fadedWave);
            }
        }
        return result;
    }

    // Exact SHA-256-gated MakeUp 9.6b shadowless_low Sodium terrain fragment shaders.
    // gaux4 is single-level (no mipmaps). Checking textureQueryLevels(gaux4) == 1 (dynamically
    // uniform across the draw) lets textureLod(..., 0.0f) run with zero implicit derivatives:
    //   1) Cutout fragments failing alpha-test discard immediately before lighting and gaux4 fetch.
    //   2) Surviving fragments skip the gaux4 UMA read when underwater, darkened, or frogAdjust == 0.
    // If gaux4 ever has a mip chain, the exact original implicit-derivative and trailing-discard path runs.
    private static String lowTerrainFrag(String s, boolean cutout) {
        String sampler = "sampler2D(iris_heap_sampler2D[gaux4], iris_heapSamplers[2u])";
        String colorInit = "vec4 blockColor = texture(iris_draw_sampler2D[tex], texcoord) * tintColor;";
        String origFogBlock = """
                \tvec3 fog_texture;
                \tif (iris_frameData.darknessFactor > 0.01f) {
                \t\tfog_texture = vec3(0.0f);
                \t} else {
                \t\tfog_texture = texture(sampler2D(iris_heap_sampler2D[gaux4], iris_heapSamplers[2u]), vec4(gl_FragCoord.xy, 1.0f - gl_FragCoord.z, gl_FragCoord.w).xy * vec2(iris_frameData.pixelSizeX, iris_frameData.pixelSizeY)).rgb;
                \t}""";
        if (!s.contains(colorInit) || !s.contains(origFogBlock)) return s;

        String earlyGuard = cutout
                ? colorInit + "\n\tbool siSingleFog = textureQueryLevels(" + sampler + ") == 1;\n"
                        + "\tif (siSingleFog && !(clamp(blockColor.a, 0.0f, 1.0f) > iris_draw_iris_currentAlphaTest)) {\n"
                        + "\t\tdiscard;\n\t}"
                : colorInit + "\n\tbool siSingleFog = textureQueryLevels(" + sampler + ") == 1;";

        String fastFogBlock = """
                \tvec3 fog_texture = vec3(0.0f);
                \tif (!siSingleFog) {
                \t\tif (iris_frameData.darknessFactor <= 0.01f) {
                \t\t\tfog_texture = texture(sampler2D(iris_heap_sampler2D[gaux4], iris_heapSamplers[2u]), vec4(gl_FragCoord.xy, 1.0f - gl_FragCoord.z, gl_FragCoord.w).xy * vec2(iris_frameData.pixelSizeX, iris_frameData.pixelSizeY)).rgb;
                \t\t}
                \t} else if (iris_frameData.isEyeInWater == 0 && iris_frameData.darknessFactor <= 0.01f && frogAdjust != 0.0f) {
                \t\tfog_texture = textureLod(sampler2D(iris_heap_sampler2D[gaux4], iris_heapSamplers[2u]), gl_FragCoord.xy * vec2(iris_frameData.pixelSizeX, iris_frameData.pixelSizeY), 0.0f).rgb;
                \t}""";

        String result = s.replace(colorInit, earlyGuard).replace(origFogBlock, fastFogBlock);
        if (cutout) {
            String trailingDiscard = "\tif (!(iris_FragData0.a > iris_draw_iris_currentAlphaTest)) {\n\t\tdiscard;\n\t}";
            if (!result.contains(trailingDiscard)) return s;
            result = result.replace(trailingDiscard,
                    "\tif (!siSingleFog && !(iris_FragData0.a > iris_draw_iris_currentAlphaTest)) {\n\t\tdiscard;\n\t}");
        }
        return result;
    }
}
