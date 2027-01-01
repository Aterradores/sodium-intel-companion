package dev.sodiumintel;

/**
 * Render-thread policy and per-frame shadow translucent caster tracker.
 *
 * <p>Two fail-closed invariants are managed here:
 * <ol>
 *   <li><b>Depth-only shadow pass ({@link #allowDepthOnlyMakeUpShadow()})</b>: true only when
 *   the active shaderpack's shadow program uses {@code BlendModeOverride.OFF} and neither
 *   {@code final}, {@code deferred}, {@code composite}, nor {@code shadowcomp} reads
 *   {@code shadowcolor0} directly. Under those conditions, opaque and cutout writes to
 *   {@code shadowcolor0} are mathematically dead because {@code shadowtex1 == shadowtex0} for
 *   opaque/cutout shadow pixels and translucent casters overwrite {@code shadowcolor0} unblended.</li>
 *   <li><b>Zero-translucent-shadow fast path ({@link #shadowTex0Equals1()})</b>: true for a frame
 *   only when the shadow pass executed {@code copyPreTranslucentDepth}, emitted zero translucent
 *   terrain draws afterward, had no Distant Horizons shadow pass, and has no shadow composite or
 *   shadow compute passes. In that case {@code shadowtex0} and {@code shadowtex1} are bit-for-bit
 *   identical for the frame.</li>
 * </ol>
 */
import java.util.regex.Pattern;

public final class ShadowPassPolicy {
    private static final boolean DISABLE_DEPTH_ONLY = Boolean.getBoolean("sodiumintel.disableDepthOnlyShadow");
    private static final boolean DISABLE_FAST_SHADOW = Boolean.getBoolean("sodiumintel.disableFastShadowVariant");
    private static final Pattern SHADOW_COLOR_0_IDENT = Pattern.compile("\\bshadowcolor0?\\b");
    private static final Pattern GLSL_COMMENTS = Pattern.compile("(?s)/\\*.*?\\*/|//[^\\r\\n]*");
    private static final Pattern UNUSED_SHADOW_COLOR_0_UNIFORM = Pattern.compile(
            "(?m)^[ \\t]*uniform[ \\t]+(?:[A-Za-z_]\\w*[ \\t]+)*shadowcolor0?[ \\t]*;[ \\t]*$");

    private static volatile boolean shadowColor0OnlyForTranslucent;
    private static volatile boolean shadowColor0CompletelyUnused;
    private static volatile boolean packHasShadowCompositeOrCompute;
    private static volatile boolean shadowDepthSamplersEqual;
    private static volatile boolean sodiumDrawTrackerApplied;
    private static volatile boolean irisShadowTrackerApplied;
    private static volatile boolean irisShadowPolicyApplied;
    private static boolean inShadowPass;
    private static boolean inPostCopyShadow;
    private static boolean drewTranslucentShadow;
    private static boolean shadowTex0Equals1;

    private ShadowPassPolicy() {}

    public static boolean evaluateShadowColor0OnlyForTranslucent(
            boolean hasShadow,
            boolean anyShadowBlendOverride,
            String finalFrag,
            String[] deferredFrags,
            String[] compositeFrags,
            String[] shadowCompFrags,
            boolean hasShadowCompute) {
        return evaluateShadowColor0OnlyForTranslucent(
                hasShadow, anyShadowBlendOverride, finalFrag,
                deferredFrags, compositeFrags, shadowCompFrags, null, hasShadowCompute);
    }

    public static boolean evaluateShadowColor0OnlyForTranslucent(
            boolean hasShadow,
            boolean anyShadowBlendOverride,
            String finalFrag,
            String[] deferredFrags,
            String[] compositeFrags,
            String[] shadowCompFrags,
            String[] additionalShaderSources,
            boolean hasShadowCompute) {
        if (!hasShadow || anyShadowBlendOverride || hasShadowCompute) return false;
        if (containsShadowColor0(finalFrag)) return false;
        if (anyContainsShadowColor0(deferredFrags)) return false;
        if (anyContainsShadowColor0(compositeFrags)) return false;
        if (anyContainsShadowColor0(shadowCompFrags)) return false;
        if (anyContainsShadowColor0(additionalShaderSources)) return false;
        return true;
    }

    private static boolean anyContainsShadowColor0(String[] sources) {
        if (sources == null) return false;
        for (String src : sources) {
            if (containsShadowColor0(src)) return true;
        }
        return false;
    }

    private static boolean containsShadowColor0(String source) {
        if (source == null || !SHADOW_COLOR_0_IDENT.matcher(source).find()) return false;
        if (source.contains("main(")) {
            String uncommented = GLSL_COMMENTS.matcher(source).replaceAll(" ");
            String withoutBareUniformDecl = UNUSED_SHADOW_COLOR_0_UNIFORM.matcher(uncommented).replaceAll("");
            return SHADOW_COLOR_0_IDENT.matcher(withoutBareUniformDecl).find();
        }
        return true;
    }

    public static void markSodiumDrawTrackerApplied() {
        sodiumDrawTrackerApplied = true;
    }

    public static void markIrisShadowTrackerApplied() {
        irisShadowTrackerApplied = true;
    }

    public static void markIrisShadowPolicyApplied() {
        irisShadowPolicyApplied = true;
    }

    public static boolean allShadowTrackerHooksApplied() {
        return sodiumDrawTrackerApplied && irisShadowTrackerApplied && irisShadowPolicyApplied;
    }

    static void setTrackerHooksAppliedForTest(boolean applied) {
        sodiumDrawTrackerApplied = applied;
        irisShadowTrackerApplied = applied;
        irisShadowPolicyApplied = applied;
    }

    public static void configurePack(boolean depthOnlySafe, boolean hasShadowCompOrCompute) {
        configurePack(depthOnlySafe, hasShadowCompOrCompute, true);
    }

    public static void configurePack(boolean depthOnlySafe, boolean hasShadowCompOrCompute, boolean depthSamplersEqual) {
        configurePack(depthOnlySafe, false, hasShadowCompOrCompute, depthSamplersEqual);
    }

    public static void configurePack(
            boolean depthOnlySafe,
            boolean shadowColor0CompletelyUnusedInPack,
            boolean hasShadowCompOrCompute,
            boolean depthSamplersEqual) {
        shadowColor0OnlyForTranslucent = depthOnlySafe;
        shadowColor0CompletelyUnused = depthOnlySafe && shadowColor0CompletelyUnusedInPack;
        packHasShadowCompositeOrCompute = hasShadowCompOrCompute;
        shadowDepthSamplersEqual = depthSamplersEqual;
        inPostCopyShadow = false;
        drewTranslucentShadow = false;
        shadowTex0Equals1 = false;
    }

    public static boolean allowDepthOnlyMakeUpShadow() {
        return !DISABLE_DEPTH_ONLY && shadowColor0OnlyForTranslucent;
    }

    /**
     * True only when {@link #allowDepthOnlyMakeUpShadow()} holds AND no shader in the entire
     * active pack (including all gbuffers programs) references {@code shadowcolor} or {@code shadowcolor0}.
     */
    public static boolean allowDepthOnlyComplementaryShadow() {
        return !DISABLE_DEPTH_ONLY && shadowColor0CompletelyUnused;
    }

    public static boolean fastShadowVariantEnabled() {
        return !DISABLE_FAST_SHADOW;
    }

    public static void beginFrame() {
        inShadowPass = false;
        inPostCopyShadow = false;
        drewTranslucentShadow = false;
        shadowTex0Equals1 = false;
    }

    public static void beginShadowPass() {
        inShadowPass = true;
        inPostCopyShadow = false;
        drewTranslucentShadow = false;
        shadowTex0Equals1 = false;
    }

    public static boolean inShadowPass() {
        return inShadowPass;
    }

    public static void beginPostCopy(boolean shouldRenderDH) {
        inPostCopyShadow = true;
        if (shouldRenderDH) {
            drewTranslucentShadow = true;
        }
    }

    public static void markDrawIssued() {
        if (inPostCopyShadow) {
            drewTranslucentShadow = true;
        }
    }

    public static void endShadowPass() {
        inShadowPass = false;
        if (inPostCopyShadow) {
            inPostCopyShadow = false;
            shadowTex0Equals1 = !drewTranslucentShadow
                    && !packHasShadowCompositeOrCompute
                    && shadowDepthSamplersEqual
                    && allShadowTrackerHooksApplied();
        } else {
            shadowTex0Equals1 = false;
        }
    }

    public static boolean shadowTex0Equals1() {
        return !DISABLE_FAST_SHADOW && shadowTex0Equals1 && shadowDepthSamplersEqual && allShadowTrackerHooksApplied();
    }

    public static void reset() {
        shadowColor0OnlyForTranslucent = false;
        shadowColor0CompletelyUnused = false;
        packHasShadowCompositeOrCompute = false;
        shadowDepthSamplersEqual = false;
        inShadowPass = false;
        inPostCopyShadow = false;
        drewTranslucentShadow = false;
        shadowTex0Equals1 = false;
        CutoutPrepassPolicy.reset();
        WindPausePolicy.reset();
    }
}
