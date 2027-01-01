package dev.sodiumintel;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** Fail-closed recognition of the audited MakeUp 9.6b five-step, strength-0.7 AO. */
public final class MakeUpShaderPolicy {
    public static final String SUPPORTED_IRIS_VERSION = "1.12.3+mc26.3";

    private static final String IRIS_AO_FINGERPRINT = "304c3ccf00c91c69da44f3a1132c6916e8c50fa11f7c16266e3ecdce59217011";
    private static final String IRIS_DEPTH_FINGERPRINT = "1c3263c0d1b9b0a66c717248b764c50f52e68e7e38056a012367733013905151";
    private static final String IRIS_MAIN_FINGERPRINT = "506e79831d7fd8a1d89fb02ab587cce22d6d39dca13d5fdae37a5bd8f474b9dc";
    private static final String IRIS_SOURCE_FINGERPRINT = "723ccd5440daa1a6237c5580066e3c74a12522c46e9a4167efebc026b9ff43fc";
    private static final Pattern COMMENTS = Pattern.compile("(?s)/\\*.*?\\*/|//[^\\r\\n]*");
    private static final Pattern NUMBER = Pattern.compile(
            "(?<![\\w.])(?:\\d+\\.\\d*|\\.\\d+|\\d+)(?:[eE][+-]?\\d+)?(?:[fF])?(?![\\w.])");
    private static final Pattern TOKEN = Pattern.compile(
            "(?<![\\w.])(?:\\d+\\.\\d*|\\.\\d+|\\d+)(?:[eE][+-]?\\d+)?(?:[fFuU])?(?![\\w.])"
                    + "|[A-Za-z_]\\w*|<<=|>>=|\\+\\+|--|<<|>>|<=|>=|==|!=|&&|\\|\\||\\^\\^|[+*/%&|^!\\-]=|\\S");
    private static final Pattern AO_RESULT = Pattern.compile(
            "\\bfloat\\s+final_ao\\s*=\\s*mix\\s*\\(\\s*dbao\\s*\\(\\s*dither\\s*\\)\\s*,\\s*1(?:\\.0*)?[fF]?\\s*,\\s*ao_att\\s*\\)\\s*;");
    private static final Pattern AO_HEADER = Pattern.compile("\\bfloat\\s+dbao\\s*\\(\\s*float\\s+dither\\s*\\)\\s*\\{");
    private static final Pattern AO_CALL = Pattern.compile("\\bdbao\\s*\\(\\s*dither\\s*\\)");
    private static final Pattern IDENTIFIER = Pattern.compile("\\b[A-Za-z_]\\w*\\b");
    private static final Pattern MACRO = Pattern.compile("(?m)^\\s*#\\s*(?:define|undef)\\s+([A-Za-z_]\\w*)\\b");
    private static final Pattern CONDITIONAL = Pattern.compile("(?m)^\\s*#\\s*(?:if|ifdef|ifndef|elif|else|endif)\\b");
    private static final Pattern FUNCTION_DECLARATION = Pattern.compile(
            "\\b(?:void|bool|int|uint|float|double|[biud]?vec[234]|d?mat[234](?:x[234])?)\\s+([A-Za-z_]\\w*)\\s*\\(");
    private static final Set<String> BUILTINS = Set.of("mix", "sqrt", "clamp", "fract", "cos", "sin",
            "textureLod", "texture2DLod", "sampler2D");
    private static final String IRIS_AO_GUARD = """
            if (sodiumIntelAoAttenuation == 1.0f
                    && iris_frameData.near >= 0.001f && iris_frameData.far > iris_frameData.near
                    && iris_frameData.far <= 1000000.0f && iris_frameData.far <= iris_frameData.near * 1000000.0f
                    && iris_frameData.aspectRatioInverse > 0.0f && iris_frameData.aspectRatioInverse <= 10000.0f
                    && iris_frameData.fovYInverse > 0.0f && iris_frameData.fovYInverse <= 10000.0f
                    && dither >= 0.0f && dither <= 1.0f) {
                return 1.0f;
            }
            """;

    private MakeUpShaderPolicy() {
    }

    public static boolean isSupportedIrisVersion(String version) {
        return SUPPORTED_IRIS_VERSION.equals(version);
    }

    public static String optimizeAo(String source) {
        if (!source.contains("dbao") || !source.contains("final_ao")) return source;
        String clean = withoutComments(source);
        String ao = function(clean, "dbao");
        String depth = function(clean, "ld");
        String main = function(clean, "main");
        if (ao == null || depth == null || main == null
                || !dependenciesUnmodified(clean, ao + depth + main)
                || !AO_RESULT.matcher(clean).find()) return source;
        // Only the emitted Iris variant is a production input. A raw pack excerpt
        // does not establish its uniform/resource declarations or the caller scope.
        if (!IRIS_AO_FINGERPRINT.equals(hash(normalize(ao)))
                || !IRIS_DEPTH_FINGERPRINT.equals(hash(normalize(depth)))
                || !IRIS_MAIN_FINGERPRINT.equals(hash(normalize(main)))
                // Pin declarations and the remaining helpers too: a changed depthtex0
                // index or mutable substitute for the uniform block invalidates the proof.
                || !IRIS_SOURCE_FINGERPRINT.equals(hash(normalize(clean)))) return source;
        var match = AO_RESULT.matcher(source);
        if (!match.find()) return source;
        int start = match.start();
        int end = match.end();
        if (match.find()) return source;
        String result = source.substring(0, start)
                + AO_CALL.matcher(source.substring(start, end)).replaceFirst("dbao(dither, ao_att)")
                + source.substring(end);
        var header = AO_HEADER.matcher(result);
        if (!header.find()) return source;
        int headerStart = header.start();
        int headerEnd = header.end();
        if (header.find()) return source;
        // With normalized depth, positive bounded projection values and dither, the
        // audited function is finite and in [sqrt(0.3),1]. mix(x,1,1) is exactly 1;
        // every other weight, NaN weight or unsupported projection retains the old call.
        // All AO samples use explicit LOD 0, so per-fragment control changes no derivatives.
        // Retain the caller's mix and color operations in their original order.
        // The exact source fingerprint also proves this new parameter name is unused.
        return result.substring(0, headerStart)
                + "float dbao(float dither, float sodiumIntelAoAttenuation) {\n" + IRIS_AO_GUARD
                + result.substring(headerEnd);
    }

    public static String functionFingerprint(String source, String name) {
        String function = function(withoutComments(source), name);
        return function == null ? "missing" : hash(normalize(function));
    }

    public static String diagnosticKind(String source) {
        String clean = withoutComments(source);
        if (function(clean, "dbao") != null) return "deferred-ao";
        if (function(clean, "ssGodrays") != null) return "composite-godrays";
        return null;
    }

    private static String withoutComments(String source) {
        // A comment separates GLSL tokens: float/**/sqrt must not become floatsqrt.
        return COMMENTS.matcher(source).replaceAll(" ");
    }

    private static boolean dependenciesUnmodified(String source, String auditedFunctions) {
        if (CONDITIONAL.matcher(source).find()
                || Pattern.compile("\\b(?:precision|mediump|lowp|precise)\\b").matcher(source).find()) return false;
        Set<String> dependencies = new HashSet<>(BUILTINS);
        var identifiers = IDENTIFIER.matcher(auditedFunctions);
        while (identifiers.find()) dependencies.add(identifiers.group());
        var macros = MACRO.matcher(source);
        while (macros.find()) if (dependencies.contains(macros.group(1))) return false;
        // GLSL permits user overloads of builtin functions. The audited text alone
        // cannot prove the finite result if sqrt/clamp/etc resolve to such a body.
        var declarations = FUNCTION_DECLARATION.matcher(source);
        while (declarations.find()) if (BUILTINS.contains(declarations.group(1))) return false;
        return true;
    }

    private static String function(String source, String name) {
        var header = Pattern.compile("\\b" + (name.equals("main") ? "void" : "float") + "\\s+" + Pattern.quote(name)
                + "\\s*\\([^)]*\\)\\s*\\{").matcher(source);
        if (!header.find()) return null;
        int start = header.start();
        int position = header.end();
        int depth = 1;
        while (position < source.length() && depth > 0) {
            char token = source.charAt(position++);
            if (token == '{') depth++;
            if (token == '}') depth--;
        }
        if (depth != 0 || header.find()) return null;
        return source.substring(start, position);
    }

    private static String normalize(String source) {
        var tokens = TOKEN.matcher(source);
        var output = new StringBuilder();
        while (tokens.find()) {
            String token = tokens.group();
            output.append(NUMBER.matcher(token).matches() ? canonicalNumber(token) : token).append('\u001f');
        }
        return output.toString();
    }

    private static String canonicalNumber(String number) {
        // Integer division and float division differ. Keep integers (including
        // leading zeroes) distinct; uint suffixes never match NUMBER in the first place.
        if (!number.matches(".*[.eEfF].*")) return "I:" + number;
        return "F:" + new BigDecimal(number.replaceFirst("[fF]$", "")).stripTrailingZeros().toPlainString();
    }

    static String hash(String source) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
