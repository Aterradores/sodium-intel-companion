package dev.sodiumintel;

/**
 * Render-thread controller and thread-local pipeline-build state for the CUTOUT-only
 * alpha-test depth prepass + {@code VK_COMPARE_OP_EQUAL} shading pass.
 *
 * <p>Fail-closed invariants:
 * <ul>
 *   <li>Disabled unless a compatible heavy CUTOUT shader has successfully compiled and attached
 *   its depth-prepass and {@code EQUAL}-depth shading pipeline variants ({@link #markPackReady()}).</li>
 *   <li>Never runs during the shadow pass or for translucent / non-discard layers.</li>
 *   <li>Reset on every shaderpack reload or pipeline destroy ({@link #reset()}).</li>
 *   <li>Kill-switch: {@code -Dsodiumintel.disableCutoutPrepass=true}.</li>
 * </ul>
 */
public final class CutoutPrepassPolicy {
    public enum Phase { NONE, DEPTH_PREPASS, EQUAL_SHADE }

    private static final boolean DISABLED = Boolean.getBoolean("sodiumintel.disableCutoutPrepass");
    private static final ThreadLocal<Boolean> BUILDING_EQUAL_DEPTH = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static volatile boolean packReady;
    private static Phase activePhase = Phase.NONE;

    private CutoutPrepassPolicy() {}

    public static boolean isEnabled() {
        return !DISABLED;
    }

    public static void markPackReady() {
        packReady = true;
    }

    public static boolean isPackReady() {
        return !DISABLED && packReady;
    }

    public static boolean canRunMainCutoutPrepass(boolean isTranslucent, boolean supportsFragmentDiscard, boolean inShadowPass) {
        return !DISABLED
                && packReady
                && activePhase == Phase.NONE
                && !isTranslucent
                && supportsFragmentDiscard
                && !inShadowPass;
    }

    public static boolean isActive() {
        return activePhase != Phase.NONE;
    }

    public static boolean isPrepassActive() {
        return activePhase == Phase.DEPTH_PREPASS;
    }

    public static boolean isEqualShadeActive() {
        return activePhase == Phase.EQUAL_SHADE;
    }

    public static void beginPrepass() {
        activePhase = Phase.DEPTH_PREPASS;
    }

    public static void beginEqualShade() {
        activePhase = Phase.EQUAL_SHADE;
    }

    public static void end() {
        activePhase = Phase.NONE;
    }

    public static void beginEqualDepthBuild() {
        BUILDING_EQUAL_DEPTH.set(Boolean.TRUE);
    }

    public static void endEqualDepthBuild() {
        BUILDING_EQUAL_DEPTH.set(Boolean.FALSE);
    }

    public static boolean isBuildingEqualDepth() {
        return Boolean.TRUE.equals(BUILDING_EQUAL_DEPTH.get());
    }

    public static void reset() {
        packReady = false;
        activePhase = Phase.NONE;
    }
}
