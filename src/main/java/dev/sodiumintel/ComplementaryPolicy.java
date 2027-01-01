package dev.sodiumintel;

/**
 * Exact SHA-256-gated, fail-closed Vulkan shader optimizations for Complementary v4.7.2 High
 * after Iris has finished its Vulkan transformation.
 *
 * <p>Kill-switch: {@code -Dsodiumintel.disableComplementaryOptimizations=true}.
 */
public final class ComplementaryPolicy {
    public enum Stage { TERRAIN_VERT, TERRAIN_CUTOUT, SHADOW_VERT, SHADOW_CUTOUT, SHADOW_SOLID }

    private static final boolean DISABLED = Boolean.getBoolean("sodiumintel.disableComplementaryOptimizations");

    public static final String HASH_TERRAIN_VERT = "5e2a1ccb55807c046aa1f43c62369fbed33628f57f8bebf6d93061c0fd73d01c";
    public static final String HASH_TERRAIN_CUTOUT = "c5de9fec08746532842cd320b5d134d57b85c2059cb2f3bd8435f75f344809bd";
    public static final String HASH_SHADOW_VERT = "d6801b7c57725239dda8bdc22295727e62a48cbce8dcc85bad324a9052b6ea5c";
    public static final String HASH_SHADOW_CUTOUT = "5ec1290a2887787bf1143b0d76d91ff3b4a6fdd40c91fcb70a2a60e00aa483e0";
    public static final String HASH_SHADOW_SOLID = "60e3bee9a3e004bba7309f9a632f584543882270bec30d8187c9d64677da270b";

    private ComplementaryPolicy() {}

    public static boolean isEnabled() {
        return !DISABLED;
    }

    public static boolean candidate(String source) {
        if (DISABLED || source == null) return false;
        return source.contains("albedocheck")
                || source.contains("doWaterShadowCaustics")
                || (source.contains("WavingBlocks(") && source.contains("u_TexCoordShrink"));
    }

    public static Stage identify(String source) {
        if (!candidate(source)) return null;
        return switch (MakeUpShaderPolicy.hash(source.replace("\r\n", "\n"))) {
            case HASH_TERRAIN_VERT -> Stage.TERRAIN_VERT;
            case HASH_TERRAIN_CUTOUT -> Stage.TERRAIN_CUTOUT;
            case HASH_SHADOW_VERT -> Stage.SHADOW_VERT;
            case HASH_SHADOW_CUTOUT -> Stage.SHADOW_CUTOUT;
            case HASH_SHADOW_SOLID -> Stage.SHADOW_SOLID;
            default -> null;
        };
    }

    public static String optimize(String source, boolean enabled, boolean compatibleDriver) {
        return optimize(source, enabled, compatibleDriver, false);
    }

    public static String optimize(String source, boolean enabled, boolean compatibleDriver, boolean depthOnlyShadow) {
        if (DISABLED || !enabled || !compatibleDriver) return source;
        Stage stage = identify(source);
        if (stage == null) return source;
        String glsl = source.replace("\r\n", "\n");
        return switch (stage) {
            case TERRAIN_CUTOUT -> terrainCutout(glsl);
            case SHADOW_VERT -> shadowVert(glsl);
            case SHADOW_CUTOUT -> shadowCutout(glsl, depthOnlyShadow);
            case SHADOW_SOLID -> depthOnlyShadow ? shadowSolidDepthOnly(glsl) : source;
            case TERRAIN_VERT -> terrainVert(glsl);
        };
    }

    /**
     * Removes provably unread {@code irs_Tangent} diamond-tangent decoding and
     * {@code texelFetch(u_SectionTimeInfo)} chunk-fade fetches from Complementary High
     * Sodium {@code TERRAIN_VERT} ({@code 5e2a1ccb...}).
     */
    private static String terrainVert(String s) {
        String out = s
                .replace("\tirs_Tangent = decode_diamond_tangent_with_sign(irs_Normal, (int(iris_Normal >> 24u)), (a_LightAndData.z & 1u) != 0u);\n", "")
                .replace("\tint chunkId = int(_draw_id);\n"
                        + "\tint chunkFade = texelFetch(iris_draw_isamplerBuffer[u_SectionTimeInfo], int((iris_RegionID * 256u) + uint(chunkId))).r;\n"
                        + "\tfloat fade = clamp(float(iris_CurrentTime - chunkFade) * u_FadePeriodInv, 0.0f, 1.0f);\n"
                        + "\tmc_chunkFade = (chunkFade < 0) ? 1.0f : fade;\n", "");
        if (WindPausePolicy.isEnabled()) {
            String origWave = "\tvec3 wave = WavingBlocks(position.xyz, istopv, lmCoord.y);\n\tposition.xyz += wave;";
            String fadedWave = "\t" + WindPausePolicy.glslFadeDeclarations("length(position.xyz)") + "\n"
                    + "\tif (siWindFade > 0.0f) {\n"
                    + "\t\tposition.xyz += WavingBlocks(position.xyz, istopv, lmCoord.y) * siWindFade;\n"
                    + "\t}";
            out = out.replace(origWave, fadedWave);
        }
        return out;
    }

    /**
     * Hardware wind-pause {@code STATIC} dead-zone vertex shader for Complementary High
     * ({@code TERRAIN_VERT} {@code 5e2a1ccb...} and {@code SHADOW_VERT} {@code d6801b7c...}).
     * Omits all {@code WavingBlocks} trigonometry while preserving water caustics in shadows.
     */
    public static String staticWindVert(String source, boolean enabled, boolean compatibleDriver) {
        if (DISABLED || !enabled || !compatibleDriver || !WindPausePolicy.isEnabled()) return null;
        Stage stage = identify(source);
        if (stage == Stage.TERRAIN_VERT) {
            String glsl = source.replace("\r\n", "\n");
            String out = glsl
                    .replace("\tirs_Tangent = decode_diamond_tangent_with_sign(irs_Normal, (int(iris_Normal >> 24u)), (a_LightAndData.z & 1u) != 0u);\n", "")
                    .replace("\tint chunkId = int(_draw_id);\n"
                            + "\tint chunkFade = texelFetch(iris_draw_isamplerBuffer[u_SectionTimeInfo], int((iris_RegionID * 256u) + uint(chunkId))).r;\n"
                            + "\tfloat fade = clamp(float(iris_CurrentTime - chunkFade) * u_FadePeriodInv, 0.0f, 1.0f);\n"
                            + "\tmc_chunkFade = (chunkFade < 0) ? 1.0f : fade;\n", "");
            String origWave = "\tfloat istopv = vec4((_vert_tex_diffuse_coord_bias * u_TexCoordShrink) + _vert_tex_diffuse_coord, 0.0f, 1.0f).t < iris_MidTex.t ? 1.0f : 0.0f;\n"
                    + "\tvec3 wave = WavingBlocks(position.xyz, istopv, lmCoord.y);\n"
                    + "\tposition.xyz += wave;\n";
            if (!out.contains(origWave)) return null;
            return out.replace(origWave, "");
        }
        if (stage == Stage.SHADOW_VERT) {
            return shadowVertStatic(source.replace("\r\n", "\n"));
        }
        return null;
    }

    public static String cutoutDepthPrepassVertStatic(String source, boolean enabled, boolean compatibleDriver) {
        if (DISABLED || !enabled || !compatibleDriver || !WindPausePolicy.isEnabled()) return null;
        return buildCutoutDepthPrepassVert(source, true);
    }

    /**
     * Moves the trailing {@code iris_draw_iris_currentAlphaTest} check ahead of the 500-line PBR,
     * shadow, and specular block in Complementary High {@code TERRAIN_CUTOUT}. {@code albedo.a} is
     * never modified inside the block, so alpha-fringe fragments discard before PBR/shadow ALU.
     */
    private static String terrainCutout(String s) {
        String orig = "\tfloat albedocheck = albedo.a;\n\tif (albedocheck > 1.0E-5f) {";
        String fast = "\tfloat albedocheck = albedo.a;\n\tif (albedocheck > 1.0E-5f && albedocheck > iris_draw_iris_currentAlphaTest) {";
        if (!s.contains(orig)) return s;
        return s.replace(orig, fast);
    }

    /**
     * Exact depth-only alpha-test prepass fragment shader for Complementary High {@code TERRAIN_CUTOUT}.
     * Uses identical {@code mipmapDisabling} branching, {@code texCoord}, and alpha threshold while
     * omitting all 4 MRT color outputs, PBR, normal maps, shadows, and specular calculations.
     */
    public static String cutoutDepthPrepassFrag(String source, boolean enabled, boolean compatibleDriver) {
        if (DISABLED || !enabled || !compatibleDriver) return null;
        if (identify(source) != Stage.TERRAIN_CUTOUT) return null;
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
                layout(location = 2, component = 0) in float mipmapDisabling;
                layout(location = 5, component = 0) in vec2 texCoord;
                void main() {
                \tfloat a = (mipmapDisabling < 0.25f)
                \t\t? texture(iris_draw_sampler2D[0u], texCoord).a
                \t\t: textureLod(iris_draw_sampler2D[0u], texCoord, 0).a;
                \tif (!(a > 1.0E-5f && a > iris_draw_iris_currentAlphaTest)) {
                \t\tdiscard;
                \t}
                }
                """;
    }

    /**
     * Stripped depth-prepass vertex shader for Complementary High Sodium {@code TERRAIN_VERT}.
     * Computes bit-for-bit identical {@code gl_Position} (including {@code WavingBlocks},
     * {@code TAAJitter}, and reverse-Z), {@code texCoord}, and {@code mipmapDisabling} while
     * eliminating 13 unused output varyings, {@code decodeOct24}, {@code decode_diamond_tangent_with_sign},
     * {@code texelFetch(u_SectionTimeInfo)}, {@code inverse(mat3(u_ModelViewMatrix))}, and 240 lines
     * of material PBR classification.
     */
    public static String cutoutDepthPrepassVert(String source, boolean enabled, boolean compatibleDriver) {
        if (DISABLED || !enabled || !compatibleDriver) return null;
        return buildCutoutDepthPrepassVert(source, false);
    }

    private static String buildCutoutDepthPrepassVert(String source, boolean staticZone) {
        if (identify(source) != Stage.TERRAIN_VERT) return null;
        String glsl = source.replace("\r\n", "\n");
        int vertInitStart = glsl.indexOf("void _vert_init() {");
        int vertInitEnd = glsl.indexOf("\n}\n", vertInitStart);
        int depthMainStart = glsl.indexOf("void iris_depthMain() {");
        int depthMainEnd = glsl.indexOf("\n}\nvoid main()", depthMainStart);
        if (vertInitStart < 0 || vertInitEnd < 0 || depthMainStart < 0 || depthMainEnd < 0) return null;

        String slimVertInit = """
                void _vert_init() {
                \t_vert_position = ((_deinterleave_u20x3(a_Position) * VERTEX_SCALE) + VERTEX_OFFSET);
                \t_vert_tex_diffuse_coord = _get_texcoord();
                \t_vert_tex_diffuse_coord_bias = _get_texcoord_bias();
                \t_vert_tex_light_coord = vec2(a_LightAndData.xy);
                \t_draw_id = a_LightAndData[3];
                }""";

        String waveSnippet;
        if (staticZone) {
            waveSnippet = "";
        } else if (WindPausePolicy.isEnabled()) {
            waveSnippet = """
                    \tif (e == 59.0f || e == 104.0f || e == 31.0f || e == 175.0f || e == 176.0f || e == 6.0f) {
                    \t\t%s
                    \t\tif (siWindFade > 0.0f) {
                    \t\t\tvec2 lm = (iris_frameData.iris_LightmapTextureMatrix * vec4(_vert_tex_light_coord, 0.0f, 1.0f)).xy;
                    \t\t\tlm = clamp((lm - 0.03125f) * 1.06667f, 0.0f, 1.0f);
                    \t\t\tfloat istopv = vec4((_vert_tex_diffuse_coord_bias * u_TexCoordShrink) + _vert_tex_diffuse_coord, 0.0f, 1.0f).t < iris_MidTex.t ? 1.0f : 0.0f;
                    \t\t\tposition.xyz += WavingBlocks(position.xyz, istopv, lm.y) * siWindFade;
                    \t\t}
                    \t}
                    """.formatted(WindPausePolicy.glslFadeDeclarations("length(position.xyz)"));
        } else {
            waveSnippet = """
                    \tif (e == 59.0f || e == 104.0f || e == 31.0f || e == 175.0f || e == 176.0f || e == 6.0f) {
                    \t\tvec2 lm = (iris_frameData.iris_LightmapTextureMatrix * vec4(_vert_tex_light_coord, 0.0f, 1.0f)).xy;
                    \t\tlm = clamp((lm - 0.03125f) * 1.06667f, 0.0f, 1.0f);
                    \t\tfloat istopv = vec4((_vert_tex_diffuse_coord_bias * u_TexCoordShrink) + _vert_tex_diffuse_coord, 0.0f, 1.0f).t < iris_MidTex.t ? 1.0f : 0.0f;
                    \t\tposition.xyz += WavingBlocks(position.xyz, istopv, lm.y);
                    \t}
                    """;
        }

        String slimDepthMain = """
                void iris_depthMain() {
                \t_vert_init();
                \tvec4 position = iris_frameData.gbufferModelViewInverse * u_ModelViewMatrix * getVertexPosition();
                \ttexCoord = (mat4(1.0f) * vec4((_vert_tex_diffuse_coord_bias * u_TexCoordShrink) + _vert_tex_diffuse_coord, 0.0f, 1.0f)).xy;
                \tfloat e = iris_Entity.x;
                \tmipmapDisabling = 0.0f;
                \tif (e >= 10008.0f) {
                \t\tif (e == 10008.0f || e == 10106.0f || e == 10107.0f || e == 10388.0f || e == 10392.0f
                \t\t\t|| e == 10432.0f || e == 11008.0f || e == 11020.0f || e == 11024.0f || e == 11028.0f
                \t\t\t|| e == 11048.0f || e == 11052.0f || e == 11056.0f || e == 11064.0f || e == 11084.0f
                \t\t\t|| e == 11088.0f || e == 11092.0f || e == 11108.0f || e == 11200.0f) {
                \t\t\tmipmapDisabling = 1.0f;
                \t\t}
                \t}
                %s\tgl_Position = iris_undoRevZ(u_ProjectionMatrix) * iris_frameData.gbufferModelView * position;
                \tgl_Position.xy = TAAJitter(gl_Position.xy, gl_Position.w);
                }""".formatted(waveSnippet);

        String rebuilt = glsl.substring(0, vertInitStart)
                + slimVertInit
                + glsl.substring(vertInitEnd + 2, depthMainStart)
                + slimDepthMain
                + glsl.substring(depthMainEnd + 2);
        return rebuilt
                .replace("layout(location = 1, component = 3) out float mat;\n", "")
                .replace("layout(location = 3, component = 0) out float quarterNdotUfactor;\n", "")
                .replace("layout(location = 3, component = 1) out float specB;\n", "")
                .replace("layout(location = 3, component = 3) out float specR;\n", "")
                .replace("layout(location = 3, component = 2) out float specG;\n", "")
                .replace("layout(location = 1, component = 0) out float extraSpecular;\n", "")
                .replace("layout(location = 1, component = 1) out vec2 lmCoord;\n", "")
                .replace("layout(location = 2, component = 1) out vec3 normal;\n", "")
                .replace("layout(location = 4, component = 0) out vec3 sunVec;\n", "")
                .replace("layout(location = 6, component = 0) out vec3 upVec;\n", "")
                .replace("layout(location = 0, component = 0) out vec4 color;\n", "")
                .replace("layout(location = 7, component = 0) out vec4 vTexCoordAM;\n", "")
                .replace("layout(location = 5, component = 2) out vec2 vTexCoord;\n", "");
    }

    /**
     * Guards the four redundant {@code mat4 * vec4} shadow round-trip multiplies in Complementary High
     * {@code SHADOW_VERT} so non-waving blocks (including oak leaves and all solid blocks) evaluate
     * {@code gl_Position = iris_ftransform()} directly.
     */
    private static String shadowVert(String s) {
        String orig = """
                \tlmCoord = (iris_frameData.iris_LightmapTextureMatrix * vec4(_vert_tex_light_coord, 0.0f, 1.0f)).xy;
                \tlmCoord = clamp((lmCoord - 0.03125f) * 1.06667f, 0.0f, 1.0f);
                \tposition = iris_frameData.shadowModelViewInverse * iris_frameData.shadowProjectionInverse * iris_ftransform();
                \tmat = 0;
                \tif (iris_Entity.x == 79) mat = 1;
                \tif (iris_Entity.x == 7979) mat = 3;
                \tif (iris_Entity.x == 8) {
                \t\tmat = 2;
                \t}
                \tfloat istopv = vec4((_vert_tex_diffuse_coord_bias * u_TexCoordShrink) + _vert_tex_diffuse_coord, 0.0f, 1.0f).t < iris_MidTex.t ? 1.0f : 0.0f;
                \tposition.xyz += WavingBlocks(position.xyz, istopv, lmCoord.y);
                \tgl_Position = iris_frameData.shadowProjection * iris_frameData.shadowModelView * position;""";
        if (!s.contains(orig)) return s;
        String waveApply = WindPausePolicy.isEnabled()
                ? "\t\t" + WindPausePolicy.glslFadeDeclarations("length(position.xyz)") + "\n"
                        + "\t\tif (siWindFade > 0.0f) {\n"
                        + "\t\t\tlmCoord = (iris_frameData.iris_LightmapTextureMatrix * vec4(_vert_tex_light_coord, 0.0f, 1.0f)).xy;\n"
                        + "\t\t\tlmCoord = clamp((lmCoord - 0.03125f) * 1.06667f, 0.0f, 1.0f);\n"
                        + "\t\t\tfloat istopv = vec4((_vert_tex_diffuse_coord_bias * u_TexCoordShrink) + _vert_tex_diffuse_coord, 0.0f, 1.0f).t < iris_MidTex.t ? 1.0f : 0.0f;\n"
                        + "\t\t\tposition.xyz += WavingBlocks(position.xyz, istopv, lmCoord.y) * siWindFade;\n"
                        + "\t\t}"
                : "\t\tlmCoord = (iris_frameData.iris_LightmapTextureMatrix * vec4(_vert_tex_light_coord, 0.0f, 1.0f)).xy;\n"
                        + "\t\tlmCoord = clamp((lmCoord - 0.03125f) * 1.06667f, 0.0f, 1.0f);\n"
                        + "\t\tfloat istopv = vec4((_vert_tex_diffuse_coord_bias * u_TexCoordShrink) + _vert_tex_diffuse_coord, 0.0f, 1.0f).t < iris_MidTex.t ? 1.0f : 0.0f;\n"
                        + "\t\tposition.xyz += WavingBlocks(position.xyz, istopv, lmCoord.y);";
        String fast = """
                \tmat = 0;
                \tif (iris_Entity.x == 79) mat = 1;
                \telse if (iris_Entity.x == 7979) mat = 3;
                \telse if (iris_Entity.x == 8) mat = 2;
                \tvec4 siClip = iris_ftransform();
                \tif (iris_Entity.x == 59 || iris_Entity.x == 104 || iris_Entity.x == 31 || iris_Entity.x == 175 || iris_Entity.x == 176 || iris_Entity.x == 6 || iris_Entity.x == 8) {
                \t\tposition = iris_frameData.shadowModelViewInverse * iris_frameData.shadowProjectionInverse * siClip;
                %s
                \t\tgl_Position = iris_frameData.shadowProjection * iris_frameData.shadowModelView * position;
                \t} else {
                \t\tposition = vec4(0.0f);
                \t\tgl_Position = siClip;
                \t}""".formatted(waveApply);
        return s.replace(orig, fast);
    }

    private static String shadowVertStatic(String s) {
        String orig = """
                \tlmCoord = (iris_frameData.iris_LightmapTextureMatrix * vec4(_vert_tex_light_coord, 0.0f, 1.0f)).xy;
                \tlmCoord = clamp((lmCoord - 0.03125f) * 1.06667f, 0.0f, 1.0f);
                \tposition = iris_frameData.shadowModelViewInverse * iris_frameData.shadowProjectionInverse * iris_ftransform();
                \tmat = 0;
                \tif (iris_Entity.x == 79) mat = 1;
                \tif (iris_Entity.x == 7979) mat = 3;
                \tif (iris_Entity.x == 8) {
                \t\tmat = 2;
                \t}
                \tfloat istopv = vec4((_vert_tex_diffuse_coord_bias * u_TexCoordShrink) + _vert_tex_diffuse_coord, 0.0f, 1.0f).t < iris_MidTex.t ? 1.0f : 0.0f;
                \tposition.xyz += WavingBlocks(position.xyz, istopv, lmCoord.y);
                \tgl_Position = iris_frameData.shadowProjection * iris_frameData.shadowModelView * position;""";
        if (!s.contains(orig)) return null;
        String fastStatic = """
                \tmat = 0;
                \tif (iris_Entity.x == 79) mat = 1;
                \telse if (iris_Entity.x == 7979) mat = 3;
                \telse if (iris_Entity.x == 8) mat = 2;
                \tvec4 siClip = iris_ftransform();
                \tif (iris_Entity.x == 8) {
                \t\tposition = iris_frameData.shadowModelViewInverse * iris_frameData.shadowProjectionInverse * siClip;
                \t\tgl_Position = iris_frameData.shadowProjection * iris_frameData.shadowModelView * position;
                \t} else {
                \t\tposition = vec4(0.0f);
                \t\tgl_Position = siClip;
                \t}""";
        return s.replace(orig, fastStatic);
    }

    /**
     * Simplifies Complementary High Sodium {@code SHADOW_CUTOUT} (exclusively opaque/cutout foliage,
     * never translucent water/ice) by eliminating the dead 8-tap {@code doWaterShadowCaustics} noise
     * loop and {@code Bayer64} register-pressure bomb while preserving exact alpha-test discard.
     * When {@code depthOnlyShadow} is proven safe by {@link ShadowPassPolicy#allowDepthOnlyComplementaryShadow()},
     * omits the dead {@code iris_FragData0} ({@code shadowcolor0}) color write while Vulkan sets
     * {@code colorWriteMask = 0}.
     */
    private static String shadowCutout(String s, boolean depthOnlyShadow) {
        int mainStart = s.indexOf("void main() {");
        if (mainStart < 0) return s;
        String colorOut = depthOnlyShadow ? "" : "\tiris_FragData0 = vec4(0.0f, 0.0f, 0.0f, clamp(a, 0.0f, 1.0f));\n";
        String fastMain = """
                void main() {
                \tif (iris_frameData.blockEntityId == 138) discard;
                \tfloat a = textureLod(iris_draw_sampler2D[tex], texCoord.xy, 0).a;
                \tif (iris_frameData.blockEntityId == 200 && color.r > 0.1f) discard;
                \tif (!(a > 1.0E-4f && a > iris_draw_iris_currentAlphaTest)) discard;
                \tif (mat > 0.95f && mat < 1.05f && a < 0.51f) discard;
                %s}
                """.formatted(colorOut);
        return s.substring(0, mainStart) + fastMain;
    }

    /**
     * Depth-only variant of Complementary High {@code SHADOW_SOLID}/{@code SHADOW_TRANSLUCENT}
     * ({@code 60e3bee9...}) used only when {@link ShadowPassPolicy#allowDepthOnlyComplementaryShadow()}
     * proves zero programs in the pack read {@code shadowcolor0}. Preserves 100% of water caustics
     * and alpha discards while omitting the dead {@code iris_FragData0} write.
     */
    private static String shadowSolidDepthOnly(String s) {
        String outLine = "\tiris_FragData0 = clamp(albedo0, vec4(0.0f), vec4(1.0f));\n";
        if (!s.contains(outLine)) return s;
        return s.replace(outLine, "");
    }
}
