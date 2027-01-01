package dev.sodiumintel;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fail-closed verifier for eliding consecutive pairs of proven identity composite passes
 * (such as MakeUp Ultra Fast 9.6b {@code composite1} + {@code composite2} when DoF, Bloom,
 * TAA and Motion Blur are all disabled).
 *
 * <p>Skipping an even-length pair of single-target {@code colortex1 -> colortex1} identity passes
 * preserves exact {@code BufferFlipper} parity, {@code flippedAtLeastOnceFinal} membership (when
 * an earlier pass in the same composite stage already flipped and clamped {@code colortex1}),
 * and pixel-exact output, while eliminating two full-resolution Vulkan render passes and two
 * full-screen UMA memory round-trips per frame.
 */
public final class CompositePassElisionPolicy {
    private static final int TARGET_BUFFER = 1; // colortex1
    private static final Pattern BLOCK_COMMENTS = Pattern.compile("(?s)/\\*.*?\\*/");
    private static final Pattern LINE_COMMENTS = Pattern.compile("//[^\\r\\n]*");
    private static final Pattern ALLOWED_PREPROC = Pattern.compile("(?m)^\\s*#\\s*(?:version|extension|line)\\b[^\\r\\n]*$");
    private static final Pattern ANY_PREPROC = Pattern.compile("(?m)^\\s*#");
    private static final Pattern FORBIDDEN_TOKENS = Pattern.compile(
            "\\b(?:discard|image1D|image2D|image3D|imageCube|imageBuffer|uimage2D|iimage2D|"
                    + "atomic_uint|subroutine|gl_FragDepth|gl_FragColor|buffer)\\b|layout\\s*\\(");
    private static final Pattern MAIN_HEADER = Pattern.compile("\\bvoid\\s+main\\s*\\(\\s*(?:void)?\\s*\\)\\s*\\{");
    private static final Pattern TOKEN = Pattern.compile(
            "(?<![\\w.])(?:\\d+\\.\\d*|\\.\\d+|\\d+)(?:[eE][+-]?\\d+)?[fFuU]?(?![\\w.])"
                    + "|[A-Za-z_]\\w*|\\S");
    private static final Pattern RETURN_STMT = Pattern.compile("\\breturn\\b");

    private static final List<String> IDENTITY_VERTEX_MAIN = List.of(
            "gl_Position", "=", "gl_ModelViewProjectionMatrix", "*", "gl_Vertex", ";",
            "texcoord", "=", "gl_MultiTexCoord0", ".", "xy", ";");

    private CompositePassElisionPolicy() {
    }

    /**
     * Pure-Java descriptor of one composite slot so the policy can be exhaustively unit-tested
     * without Iris runtime classes.
     */
    public record Slot(
            String name,
            boolean valid,
            boolean hasCompute,
            boolean hasGeometryOrTess,
            String vertexSource,
            String fragmentSource,
            int[] drawBuffers,
            boolean hasMipmaps,
            boolean hasBlendOrAlphaOverride,
            boolean hasExplicitFlips,
            boolean flipsTargetBuffer,
            boolean defaultViewport) {
    }

    /**
     * Returns the sorted indices of passes that can be safely elided (always an even count,
     * currently 0 or 2), or an empty array if any proof condition fails.
     */
    public static int[] findElidablePair(Slot[] slots, boolean hasCustomImages, boolean hasStagePreFlips) {
        if (slots == null || slots.length < 3 || hasCustomImages || hasStagePreFlips) {
            return new int[0];
        }

        // Collect all active (valid program or compute) slot indices in execution order.
        List<Integer> active = new ArrayList<>();
        for (int i = 0; i < slots.length; i++) {
            Slot s = slots[i];
            if (s != null && (s.valid() || s.hasCompute())) {
                active.add(i);
            }
        }
        if (active.size() < 3) {
            return new int[0];
        }

        for (int k = 1; k + 1 < active.size(); k++) {
            int iPrev = active.get(k - 1);
            int i1 = active.get(k);
            int i2 = active.get(k + 1);
            Slot prev = slots[iPrev];
            Slot first = slots[i1];
            Slot second = slots[i2];
            if (isGuaranteedClampedProducer(prev)
                    && isProvenIdentityPass(first)
                    && isProvenIdentityPass(second)) {
                return new int[]{i1, i2};
            }
        }
        return new int[0];
    }

    static boolean isProvenIdentityPass(Slot slot) {
        if (slot == null || !slot.valid() || slot.hasCompute() || slot.hasGeometryOrTess()) {
            return false;
        }
        if (slot.hasMipmaps() || slot.hasBlendOrAlphaOverride() || slot.hasExplicitFlips()
                || !slot.flipsTargetBuffer() || !slot.defaultViewport()) {
            return false;
        }
        if (slot.drawBuffers() == null || slot.drawBuffers().length != 1 || slot.drawBuffers()[0] != TARGET_BUFFER) {
            return false;
        }
        return isIdentityVertexShader(slot.vertexSource()) && isIdentityFragmentShader(slot.fragmentSource());
    }

    static boolean isIdentityVertexShader(String source) {
        String clean = stripCommentsAndAllowedPreproc(source);
        if (clean == null || FORBIDDEN_TOKENS.matcher(clean).find()) return false;
        MainSplit split = splitSingleMain(clean);
        if (split == null) return false;
        if (!hasOnlySafeDeclarations(split.beforeMain(), false) || !split.afterMain().isBlank()) return false;
        if (!hasTexcoordVarying(split.beforeMain())) return false;
        return tokenize(split.mainBody()).equals(IDENTITY_VERTEX_MAIN);
    }

    static boolean isIdentityFragmentShader(String source) {
        String clean = stripCommentsAndAllowedPreproc(source);
        if (clean == null || FORBIDDEN_TOKENS.matcher(clean).find()) return false;
        MainSplit split = splitSingleMain(clean);
        if (split == null) return false;
        if (!hasOnlySafeDeclarations(split.beforeMain(), true) || !split.afterMain().isBlank()) return false;
        if (!hasTexcoordVarying(split.beforeMain()) || !hasColortex1Sampler(split.beforeMain())) return false;
        List<String> tokens = tokenize(split.mainBody());
        return matchesIdentityClampBody(tokens);
    }

    static boolean isGuaranteedClampedProducer(Slot slot) {
        if (slot == null || !slot.valid() || slot.hasCompute() || slot.hasGeometryOrTess()) {
            return false;
        }
        if (slot.hasBlendOrAlphaOverride() || !slot.defaultViewport() || !slot.flipsTargetBuffer()) {
            return false;
        }
        int targetOutputIndex = indexOf(slot.drawBuffers(), TARGET_BUFFER);
        if (targetOutputIndex < 0) {
            return false;
        }
        String clean = stripCommentsAndAllowedPreproc(slot.fragmentSource());
        if (clean == null || FORBIDDEN_TOKENS.matcher(clean).find()) return false;
        String body = extractMainBody(clean);
        if (body == null || RETURN_STMT.matcher(body).find()) return false;

        // Verify the trailing tail of main() unconditionally clamps blockColor at top-level depth 0
        // and writes blockColor straight into gl_FragData[targetOutputIndex] without mutating it.
        List<String> tokens = tokenize(body);
        int clampPos = findLastTopLevelClampBlockColor(tokens);
        if (clampPos < 0) return false;
        int afterClamp = clampPos + CLAMP_TOKEN_LEN;
        return verifyTrailingFragDataWrite(tokens, afterClamp, targetOutputIndex);
    }

    // Exact 22-token pattern:
    // 0:blockColor 1:= 2:clamp 3:( 4:blockColor 5:, 6:vec4 7:( 8:<0> 9:) 10:,
    // 11:vec4 12:( 13:vec3 14:( 15:<50> 16:) 17:, 18:<1> 19:) 20:) 21:;
    private static final int CLAMP_TOKEN_LEN = 22;

    private static boolean matchesIdentityClampBody(List<String> t) {
        // 0..11:  vec4 blockColor = texture2DLod ( colortex1 , texcoord , <0> ) ;
        // 12..33: blockColor = clamp ( blockColor , vec4 ( <0> ) , vec4 ( vec3 ( <50> ) , <1> ) ) ;
        // 34..40: gl_FragData [ 0 ] = blockColor ;
        if (t.size() != 41) return false;
        return t.get(0).equals("vec4")
                && t.get(1).equals("blockColor")
                && t.get(2).equals("=")
                && t.get(3).equals("texture2DLod")
                && t.get(4).equals("(")
                && t.get(5).equals("colortex1")
                && t.get(6).equals(",")
                && t.get(7).equals("texcoord")
                && t.get(8).equals(",")
                && isZeroLiteral(t.get(9))
                && t.get(10).equals(")")
                && t.get(11).equals(";")
                && matchesClampBlockColor22(t, 12)
                && t.get(34).equals("gl_FragData")
                && t.get(35).equals("[")
                && t.get(36).equals("0")
                && t.get(37).equals("]")
                && t.get(38).equals("=")
                && t.get(39).equals("blockColor")
                && t.get(40).equals(";");
    }

    private static int findLastTopLevelClampBlockColor(List<String> t) {
        int depth = 0;
        int found = -1;
        for (int i = 0; i < t.size(); i++) {
            String tok = t.get(i);
            if (tok.equals("{")) {
                depth++;
            } else if (tok.equals("}")) {
                depth--;
                if (depth < 0) return -1;
            } else if (depth == 0 && matchesClampBlockColor22(t, i)) {
                found = i;
            }
        }
        return depth == 0 ? found : -1;
    }

    private static boolean matchesClampBlockColor22(List<String> t, int i) {
        if (i < 0 || i + CLAMP_TOKEN_LEN > t.size()) return false;
        return t.get(i).equals("blockColor")
                && t.get(i + 1).equals("=")
                && t.get(i + 2).equals("clamp")
                && t.get(i + 3).equals("(")
                && t.get(i + 4).equals("blockColor")
                && t.get(i + 5).equals(",")
                && t.get(i + 6).equals("vec4")
                && t.get(i + 7).equals("(")
                && isZeroLiteral(t.get(i + 8))
                && t.get(i + 9).equals(")")
                && t.get(i + 10).equals(",")
                && t.get(i + 11).equals("vec4")
                && t.get(i + 12).equals("(")
                && t.get(i + 13).equals("vec3")
                && t.get(i + 14).equals("(")
                && isFiftyLiteral(t.get(i + 15))
                && t.get(i + 16).equals(")")
                && t.get(i + 17).equals(",")
                && isOneLiteral(t.get(i + 18))
                && t.get(i + 19).equals(")")
                && t.get(i + 20).equals(")")
                && t.get(i + 21).equals(";");
    }

    private static boolean verifyTrailingFragDataWrite(List<String> t, int start, int targetOutputIndex) {
        // Every remaining statement after clamp() must be a simple gl_FragData[k] = ... ;
        // assignment (no mutation of blockColor, no control flow), and gl_FragData[targetOutputIndex]
        // must be assigned exactly `blockColor`!
        int pos = start;
        boolean wroteTarget = false;
        String targetIdx = Integer.toString(targetOutputIndex);
        while (pos < t.size()) {
            if (pos + 6 >= t.size()
                    || !t.get(pos).equals("gl_FragData")
                    || !t.get(pos + 1).equals("[")
                    || !t.get(pos + 3).equals("]")
                    || !t.get(pos + 4).equals("=")) {
                return false;
            }
            String idx = t.get(pos + 2);
            int semi = pos + 5;
            while (semi < t.size() && !t.get(semi).equals(";")) {
                String tok = t.get(semi);
                if (tok.equals("{") || tok.equals("}") || tok.equals("=")) return false;
                semi++;
            }
            if (semi >= t.size()) return false;
            if (idx.equals(targetIdx)) {
                if (semi != pos + 6 || !t.get(pos + 5).equals("blockColor")) {
                    return false;
                }
                wroteTarget = true;
            }
            pos = semi + 1;
        }
        return wroteTarget;
    }

    private static String stripCommentsAndAllowedPreproc(String source) {
        if (source == null || source.isEmpty()) return null;
        String noComments = LINE_COMMENTS.matcher(BLOCK_COMMENTS.matcher(source).replaceAll(" ")).replaceAll(" ");
        String stripped = ALLOWED_PREPROC.matcher(noComments).replaceAll("");
        if (ANY_PREPROC.matcher(stripped).find()) {
            return null;
        }
        return stripped;
    }

    private record MainSplit(String beforeMain, String mainBody, String afterMain) {
    }

    private static MainSplit splitSingleMain(String clean) {
        Matcher m = MAIN_HEADER.matcher(clean);
        if (!m.find()) return null;
        int start = m.start();
        int bodyStart = m.end();
        int depth = 1;
        int i = bodyStart;
        while (i < clean.length() && depth > 0) {
            char c = clean.charAt(i++);
            if (c == '{') depth++;
            else if (c == '}') depth--;
        }
        if (depth != 0 || m.find()) return null;
        String before = clean.substring(0, start);
        String body = clean.substring(bodyStart, i - 1);
        String after = clean.substring(i);
        // Reject any other brace blocks (helper functions, structs, interface blocks).
        if (before.indexOf('{') >= 0 || before.indexOf('}') >= 0
                || body.indexOf('{') >= 0 || body.indexOf('}') >= 0
                || after.indexOf('{') >= 0 || after.indexOf('}') >= 0) {
            return null;
        }
        return new MainSplit(before, body, after);
    }

    private static String extractMainBody(String clean) {
        Matcher m = MAIN_HEADER.matcher(clean);
        if (!m.find()) return null;
        int bodyStart = m.end();
        int depth = 1;
        int i = bodyStart;
        while (i < clean.length() && depth > 0) {
            char c = clean.charAt(i++);
            if (c == '{') depth++;
            else if (c == '}') depth--;
        }
        if (depth != 0 || m.find()) return null;
        return clean.substring(bodyStart, i - 1);
    }

    private static final Pattern SAFE_VERTEX_DECL = Pattern.compile("^(?:const|varying|out)\\s+.*");
    private static final Pattern SAFE_FRAGMENT_DECL = Pattern.compile("^(?:const|varying|uniform|in)\\s+.*");

    private static boolean hasOnlySafeDeclarations(String beforeMain, boolean fragment) {
        Pattern allowed = fragment ? SAFE_FRAGMENT_DECL : SAFE_VERTEX_DECL;
        for (String stmt : beforeMain.split(";")) {
            String trimmed = stmt.trim().replaceAll("\\s+", " ");
            if (trimmed.isEmpty()) continue;
            if (!allowed.matcher(trimmed).matches()) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasTexcoordVarying(String beforeMain) {
        return Pattern.compile("\\b(?:varying|in|out)\\s+vec2\\s+texcoord\\s*;").matcher(beforeMain).find();
    }

    private static boolean hasColortex1Sampler(String beforeMain) {
        return Pattern.compile("\\buniform\\s+sampler2D\\s+colortex1\\s*;").matcher(beforeMain).find();
    }

    private static List<String> tokenize(String text) {
        List<String> tokens = new ArrayList<>();
        Matcher m = TOKEN.matcher(text);
        while (m.find()) {
            tokens.add(m.group());
        }
        return tokens;
    }

    private static boolean isZeroLiteral(String token) {
        return token.equals("0") || token.equals("0.0") || token.equals("0.0f") || token.equals("0.") || token.equals(".0");
    }

    private static boolean isOneLiteral(String token) {
        return token.equals("1") || token.equals("1.0") || token.equals("1.0f") || token.equals("1.");
    }

    private static boolean isFiftyLiteral(String token) {
        return token.equals("50") || token.equals("50.0") || token.equals("50.0f") || token.equals("50.");
    }

    private static int indexOf(int[] array, int target) {
        if (array == null) return -1;
        for (int i = 0; i < array.length; i++) {
            if (array[i] == target) return i;
        }
        return -1;
    }
}
