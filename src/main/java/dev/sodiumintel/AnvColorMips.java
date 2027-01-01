package dev.sodiumintel;

/** Exact Iris 1.12.3 R11G11B10 color reductions. Keep every mip and synchronization point. */
public final class AnvColorMips {
    private AnvColorMips() {}

    public static String optimize(String source) {
        String s = source.replace("\r\n", "\n");
        return switch (MakeUpShaderPolicy.hash(s)) {
            case "9081e824bb9b6376754c20c748fcb634b4f0fec3cf451b301077040fff602ba8" -> area(s);
            case "7f0467944f6870c70ba42bee3677c8f0158e281e11807f1e00902a24ff095d89" -> even(s);
            default -> source;
        };
    }

    private static String even(String s) {
        String call = "SpdDownsample(gl_WorkGroupID.xy, gl_LocalInvocationIndex, initialMips, numWorkGroups, 0);";
        return s.replace(call, """
                if (initialMips == 1u && all(equal(sourceSize & ivec2(1), ivec2(0)))) {
                    ivec2 dest = ivec2(gl_WorkGroupID.xy) * 32 + ivec2(gl_LocalInvocationIndex & 31u, gl_LocalInvocationIndex >> 5);
                    for (int i = 0; i < 4; i++, dest.y += 8) {
                        if (all(lessThan(dest, sourceSize / 2))) {
                            ivec2 p = dest * 2;
                            vec4 a = texelFetch(sourceImage, p, 0);
                            vec4 b = texelFetch(sourceImage, p + ivec2(0,1), 0);
                            vec4 c = texelFetch(sourceImage, p + ivec2(1,0), 0);
                            vec4 d = texelFetch(sourceImage, p + ivec2(1,1), 0);
                            storeMip(0, dest, SpdReduce4(a,b,c,d));
                        }
                    }
                } else {
                    SpdDownsample(gl_WorkGroupID.xy, gl_LocalInvocationIndex, initialMips, numWorkGroups, 0);
                }
                """);
    }

    private static String area(String s) {
        // For input length 2N+1 the three overlaps are N-i, N and i+1. Each row has
        // two equal vertical weights for even heights. Keep the original addition order.
        return s.replace("storeMip(0, tex, reduceArea(tex, sourceSize, 0));", """
                if (sourceSize.x >= 3 && (sourceSize.x & 1) != 0 && (sourceSize.y & 1) == 0) {
                    ivec2 p = tex * 2;
                    float a = float(size.x - tex.x) * float(size.y);
                    float b = float(size.x) * float(size.y);
                    float c = float(1 + tex.x) * float(size.y);
                    vec4 v = loadMip(0, p) * a;
                    v += loadMip(0, p + ivec2(1,0)) * b;
                    v += loadMip(0, p + ivec2(2,0)) * c;
                    v += loadMip(0, p + ivec2(0,1)) * a;
                    v += loadMip(0, p + ivec2(1,1)) * b;
                    v += loadMip(0, p + ivec2(2,1)) * c;
                    storeMip(0, tex, v / (float(sourceSize.x) * float(sourceSize.y)));
                } else {
                    storeMip(0, tex, reduceArea(tex, sourceSize, 0));
                }
                """);
    }
}
