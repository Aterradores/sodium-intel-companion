package dev.sodiumintel;

import dev.sodiumintel.CompositePassElisionPolicy.Slot;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CompositePassElisionPolicyTest {
    private static final String IDENTITY_VSH = """
            #version 120
            #extension GL_ARB_shader_texture_lod : enable
            const float sunPathRotation = -25.0;
            const int shadowMapResolution = 100;
            varying vec2 texcoord;
            void main() {
                gl_Position = gl_ModelViewProjectionMatrix * gl_Vertex;
                texcoord = gl_MultiTexCoord0.xy;
            }
            """;

    private static final String COMPOSITE1_LOW_FSH = """
            #version 120
            #extension GL_ARB_shader_texture_lod : enable
            const float sunPathRotation = -25.0;
            uniform sampler2D colortex1;
            uniform sampler2D colortex0;
            uniform float aspectRatioInverse;
            varying vec2 texcoord;
            void main() {
                vec4 blockColor = texture2DLod(colortex1, texcoord, 0);
                blockColor = clamp(blockColor, vec4(0.0), vec4(vec3(50.0), 1.0));
                /* DRAWBUFFERS:1 */
                gl_FragData[0] = blockColor;
            }
            """;

    private static final String COMPOSITE2_LOW_FSH = """
            #version 120
            #extension GL_ARB_shader_texture_lod : enable
            const bool colortex0Clear = false;
            const bool colortex1Clear = false;
            const bool colortex2Clear = false;
            uniform sampler2D colortex1;
            varying vec2 texcoord;
            void main() {
                vec4 blockColor = texture2DLod(colortex1, texcoord, 0);
                blockColor=clamp(blockColor,vec4(0.0),vec4(vec3(50.0),1.0));
                /* DRAWBUFFERS:1 */
                gl_FragData[0]=blockColor;
            }
            """;

    private static final String COMPOSITE0_LOW_FSH = """
            #version 120
            #extension GL_ARB_shader_texture_lod : enable
            const bool colortex1MipmapEnabled = true;
            uniform sampler2D colortex1;
            uniform sampler2D depthtex0;
            uniform int isEyeInWater;
            varying vec2 texcoord;
            varying float exposure;
            void main() {
                vec4 blockColor = texture2DLod(colortex1, texcoord, 0);
                if (isEyeInWater == 1) {
                    blockColor.rgb = mix(blockColor.rgb, vec3(0.1, 0.2, 0.3), 0.5);
                }
                blockColor = clamp(blockColor, vec4(0.0), vec4(vec3(50.0), 1.0));
                /* DRAWBUFFERS:16 */
                gl_FragData[0] = blockColor;
                gl_FragData[1] = vec4(exposure, 0.0, 0.0, 0.0);
            }
            """;

    private static Slot pass(String name, String vsh, String fsh, int[] drawBuffers) {
        return new Slot(name, true, false, false, vsh, fsh, drawBuffers,
                false, false, false, true, true);
    }

    @Test
    void elidesMakeUpShadowlessLowComposite1AndComposite2Pair() {
        Slot[] slots = new Slot[]{
                new Slot("composite", true, false, false, IDENTITY_VSH, COMPOSITE0_LOW_FSH,
                        new int[]{1, 6}, true, false, false, true, true),
                pass("composite1", IDENTITY_VSH, COMPOSITE1_LOW_FSH, new int[]{1}),
                pass("composite2", IDENTITY_VSH, COMPOSITE2_LOW_FSH, new int[]{1}),
                null,
                null
        };
        assertArrayEquals(new int[]{1, 2}, CompositePassElisionPolicy.findElidablePair(slots, false, false));
    }

    @Test
    void rejectsWhenBloomOrTaaOrDofIsActive() {
        String bloomFsh = COMPOSITE1_LOW_FSH.replace(
                "blockColor = clamp(",
                "blockColor.rgb += texture2DLod(colortex0, texcoord, 0).rgb;\nblockColor = clamp(");
        Slot[] withBloom = new Slot[]{
                pass("composite", IDENTITY_VSH, COMPOSITE0_LOW_FSH, new int[]{0, 1, 6}),
                pass("composite1", IDENTITY_VSH, bloomFsh, new int[]{1}),
                pass("composite2", IDENTITY_VSH, COMPOSITE2_LOW_FSH, new int[]{1})
        };
        assertEquals(0, CompositePassElisionPolicy.findElidablePair(withBloom, false, false).length);

        Slot[] withTaa = new Slot[]{
                pass("composite", IDENTITY_VSH, COMPOSITE0_LOW_FSH, new int[]{1, 6}),
                pass("composite1", IDENTITY_VSH, COMPOSITE1_LOW_FSH, new int[]{1}),
                pass("composite2", IDENTITY_VSH, COMPOSITE2_LOW_FSH, new int[]{1, 3})
        };
        assertEquals(0, CompositePassElisionPolicy.findElidablePair(withTaa, false, false).length);
    }

    @Test
    void rejectsCustomDirectivesComputesMipmapsFlipsOrUnclampedProducer() {
        Slot c0 = pass("composite", IDENTITY_VSH, COMPOSITE0_LOW_FSH, new int[]{1, 6});
        Slot c1 = pass("composite1", IDENTITY_VSH, COMPOSITE1_LOW_FSH, new int[]{1});
        Slot c2 = pass("composite2", IDENTITY_VSH, COMPOSITE2_LOW_FSH, new int[]{1});

        // Custom images or pre-flips reject.
        assertEquals(0, CompositePassElisionPolicy.findElidablePair(new Slot[]{c0, c1, c2}, true, false).length);
        assertEquals(0, CompositePassElisionPolicy.findElidablePair(new Slot[]{c0, c1, c2}, false, true).length);

        // Compute shader attached to composite1 rejects.
        Slot c1Compute = new Slot("composite1", true, true, false, IDENTITY_VSH, COMPOSITE1_LOW_FSH,
                new int[]{1}, false, false, false, true, true);
        assertEquals(0, CompositePassElisionPolicy.findElidablePair(new Slot[]{c0, c1Compute, c2}, false, false).length);

        // Compute-only slot between composite1 and composite2 rejects.
        Slot computeBetween = new Slot("compute", false, true, false, null, null,
                null, false, false, false, false, true);
        assertEquals(0, CompositePassElisionPolicy.findElidablePair(new Slot[]{c0, c1, computeBetween, c2}, false, false).length);

        // Mipmaps, blend override, explicit flips, non-default viewport on composite1 reject.
        Slot c1Mip = new Slot("composite1", true, false, false, IDENTITY_VSH, COMPOSITE1_LOW_FSH,
                new int[]{1}, true, false, false, true, true);
        Slot c1Blend = new Slot("composite1", true, false, false, IDENTITY_VSH, COMPOSITE1_LOW_FSH,
                new int[]{1}, false, true, false, true, true);
        Slot c1ExplicitFlip = new Slot("composite1", true, false, false, IDENTITY_VSH, COMPOSITE1_LOW_FSH,
                new int[]{1}, false, false, true, true, true);
        Slot c1Viewport = new Slot("composite1", true, false, false, IDENTITY_VSH, COMPOSITE1_LOW_FSH,
                new int[]{1}, false, false, false, true, false);
        assertEquals(0, CompositePassElisionPolicy.findElidablePair(new Slot[]{c0, c1Mip, c2}, false, false).length);
        assertEquals(0, CompositePassElisionPolicy.findElidablePair(new Slot[]{c0, c1Blend, c2}, false, false).length);
        assertEquals(0, CompositePassElisionPolicy.findElidablePair(new Slot[]{c0, c1ExplicitFlip, c2}, false, false).length);
        assertEquals(0, CompositePassElisionPolicy.findElidablePair(new Slot[]{c0, c1Viewport, c2}, false, false).length);

        // Preceding pass without unconditional clamp or with early return rejects.
        Slot c0Unclamped = pass("composite", IDENTITY_VSH,
                COMPOSITE0_LOW_FSH.replace("blockColor = clamp(blockColor, vec4(0.0), vec4(vec3(50.0), 1.0));", ""),
                new int[]{1, 6});
        assertEquals(0, CompositePassElisionPolicy.findElidablePair(new Slot[]{c0Unclamped, c1, c2}, false, false).length);

        Slot c0EarlyReturn = pass("composite", IDENTITY_VSH,
                COMPOSITE0_LOW_FSH.replace("if (isEyeInWater == 1) {", "if (isEyeInWater == 1) { return;"),
                new int[]{1, 6});
        assertEquals(0, CompositePassElisionPolicy.findElidablePair(new Slot[]{c0EarlyReturn, c1, c2}, false, false).length);

        // Clamp only inside conditional branch rejects.
        String conditionalClamp = """
                #version 120
                uniform sampler2D colortex1;
                varying vec2 texcoord;
                void main() {
                    vec4 blockColor = texture2DLod(colortex1, texcoord, 0);
                    if (texcoord.x > 0.5) {
                        blockColor = clamp(blockColor, vec4(0.0), vec4(vec3(50.0), 1.0));
                    }
                    gl_FragData[0] = blockColor;
                }
                """;
        Slot c0Cond = pass("composite", IDENTITY_VSH, conditionalClamp, new int[]{1});
        assertEquals(0, CompositePassElisionPolicy.findElidablePair(new Slot[]{c0Cond, c1, c2}, false, false).length);

        // Helper overload or unexpanded preprocessor directive in identity shader rejects.
        String helperOverload = "vec4 clamp(vec4 a, vec4 b, vec4 c) { return vec4(0.0); }\n" + COMPOSITE1_LOW_FSH;
        assertFalse(CompositePassElisionPolicy.isIdentityFragmentShader(helperOverload));
        assertFalse(CompositePassElisionPolicy.isIdentityFragmentShader("#define FOO 1\n" + COMPOSITE1_LOW_FSH));
        assertFalse(CompositePassElisionPolicy.isIdentityFragmentShader(
                COMPOSITE1_LOW_FSH.replace("colortex1, texcoord, 0", "colortex1, texcoord, 1")));
    }
}
