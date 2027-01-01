package dev.sodiumintel;

/**
 * Hardware zoom-aware vegetation wind dead-zone policy ({@code WindPausePolicy}).
 *
 * <p>Perceptual LOD optimization (NOT bit-exact beyond {@code effectiveRadius - FADE_WIDTH}):
 * <ul>
 *   <li>Near zone ({@code dist <= effectiveRadius - 8.0}): wind fade is {@code 1.0f} (bit-exact
 *       with Alpha.9).</li>
 *   <li>Transition band ({@code effectiveRadius - 8.0 < dist <= effectiveRadius}): GPU vertex
 *       shader applies {@code 1.0 - smoothstep(effRad - 8.0, effRad, dist)}, ramping wind amplitude
 *       smoothly to exact {@code 0.0f} at {@code effectiveRadius}.</li>
 *   <li>Dead zone ({@code minDist(sectionAABB, cam) > effectiveRadius}): section draws switch on
 *       GPU to a compiled {@code STATIC} pipeline with zero wind trigonometry and zero extra
 *       {@code BufferArena} UMA bytes.</li>
 * </ul>
 *
 * <p>Zoom sensitivity: reads the live projection matrix Y-scale ({@code |gbufferProjection[1][1]|})
 * relative to standard FOV ({@code 70 deg -> 1.428148f}) so Spyglass and zoom mods expand
 * {@code effectiveRadius} in a single frame with zero chunk rebuilds.
 *
 * <p>Kill-switch: {@code -Dsodiumintel.disableWindPause=true}.
 * Configurable base radius: {@code -Dsodiumintel.windPauseRadius=<blocks>} (default {@code 48.0}).
 */
public final class WindPausePolicy {
    public enum Zone {
        ALL_WIND,
        ALL_STATIC,
        MIXED
    }

    public static final float DEFAULT_BASE_RADIUS = 48.0f;
    public static final float FADE_WIDTH = 8.0f;
    public static final float DEFAULT_BASE_PROJ_Y = 1.428148f; // 1.0 / tan(radians(70) / 2)
    public static final float MAX_ZOOM_FACTOR = 32.0f;

    private static final boolean DISABLED = Boolean.getBoolean("sodiumintel.disableWindPause");
    private static final float BASE_RADIUS = parseBaseRadius();

    private static volatile boolean shaderFadeAllowed = true;
    private static volatile boolean packReady;

    static void configure(boolean enabled) {
        shaderFadeAllowed = enabled;
        if (!enabled) reset();
    }
    private static double camX;
    private static double camY;
    private static double camZ;
    private static float currentZoomFactor = 1.0f;
    private static float effectiveRadius = BASE_RADIUS;
    private static double effectiveRadiusSq = (double) BASE_RADIUS * (double) BASE_RADIUS;
    private static boolean frameInitialized;
    private static boolean staticZoneActive;
    private static int stateGeneration = 1;
    private static double lastGenCamX = Double.NaN;
    private static double lastGenCamY = Double.NaN;
    private static double lastGenCamZ = Double.NaN;
    private static float lastGenRadius = Float.NaN;

    private WindPausePolicy() {}

    private static float parseBaseRadius() {
        String raw = System.getProperty("sodiumintel.windPauseRadius");
        if (raw == null || raw.isBlank()) return DEFAULT_BASE_RADIUS;
        try {
            float v = Float.parseFloat(raw.trim());
            return Float.isFinite(v) ? Math.max(16.0f, Math.min(512.0f, v)) : DEFAULT_BASE_RADIUS;
        } catch (NumberFormatException ignored) {
            return DEFAULT_BASE_RADIUS;
        }
    }

    public static boolean isEnabled() {
        return !DISABLED && shaderFadeAllowed;
    }

    public static float baseRadius() {
        return BASE_RADIUS;
    }

    public static float baseProjYForFov(double fovDegrees) {
        double clamped = Math.max(1.0, Math.min(170.0, fovDegrees));
        return (float) (1.0 / Math.tan(Math.toRadians(clamped) * 0.5));
    }

    public static float computeZoomFactor(float projM11, float baseProjY) {
        if (!Float.isFinite(projM11) || !Float.isFinite(baseProjY) || baseProjY <= 1e-4f) {
            return 1.0f;
        }
        float ratio = Math.abs(projM11) / baseProjY;
        if (!Float.isFinite(ratio) || ratio < 1.0f) return 1.0f;
        return Math.min(MAX_ZOOM_FACTOR, ratio);
    }

    public static void updateFrame(float projM11, double cameraX, double cameraY, double cameraZ) {
        camX = cameraX;
        camY = cameraY;
        camZ = cameraZ;
        float zoom = computeZoomFactor(projM11, DEFAULT_BASE_PROJ_Y);
        currentZoomFactor = zoom;
        float eff = BASE_RADIUS * zoom;
        effectiveRadius = eff;
        effectiveRadiusSq = (double) eff * (double) eff;
        if (!frameInitialized
                || Math.abs(eff - lastGenRadius) > 0.25f
                || Math.abs(cameraX - lastGenCamX) > 0.5
                || Math.abs(cameraY - lastGenCamY) > 0.5
                || Math.abs(cameraZ - lastGenCamZ) > 0.5) {
            stateGeneration++;
            lastGenRadius = eff;
            lastGenCamX = cameraX;
            lastGenCamY = cameraY;
            lastGenCamZ = cameraZ;
        }
        frameInitialized = true;
    }

    public static int stateGeneration() {
        return stateGeneration;
    }

    public static void markPackReady() {
        if (isEnabled()) {
            packReady = true;
        }
    }

    public static boolean isPackReady() {
        return !DISABLED && packReady;
    }

    public static boolean isActiveForPass(boolean translucent) {
        return !DISABLED && packReady && frameInitialized && !translucent;
    }

    public static float currentZoomFactor() {
        return currentZoomFactor;
    }

    public static float effectiveRadius() {
        return effectiveRadius;
    }

    /**
     * Classifies a Sodium {@code RenderRegion} ({@code 128 x 64 x 128} blocks) against
     * {@code effectiveRadius} using exact AABB minimum/maximum squared distances to guarantee
     * every vertex in an {@code ALL_STATIC} region has distance {@code > effectiveRadius}.
     */
    public static Zone classifyRegion(int originX, int originY, int originZ) {
        return classifyBox(originX, originY, originZ,
                originX + 128, originY + 64, originZ + 128,
                camX, camY, camZ, effectiveRadiusSq);
    }

    /**
     * Returns {@code true} iff every point inside the {@code 16 x 16 x 16} section AABB lies
     * strictly beyond {@code effectiveRadius} from the player camera (zero-pop invariant).
     */
    public static boolean isSectionStatic(int sectionOriginX, int sectionOriginY, int sectionOriginZ) {
        return minDistSqToBox(sectionOriginX, sectionOriginY, sectionOriginZ,
                sectionOriginX + 16, sectionOriginY + 16, sectionOriginZ + 16,
                camX, camY, camZ) > effectiveRadiusSq;
    }

    public static Zone classifyBox(
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double px, double py, double pz,
            double radiusSq) {
        double minD2 = minDistSqToBox(minX, minY, minZ, maxX, maxY, maxZ, px, py, pz);
        if (minD2 > radiusSq) {
            return Zone.ALL_STATIC;
        }
        double maxD2 = maxDistSqToBox(minX, minY, minZ, maxX, maxY, maxZ, px, py, pz);
        if (maxD2 <= radiusSq) {
            return Zone.ALL_WIND;
        }
        return Zone.MIXED;
    }

    public static double minDistSqToBox(
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double px, double py, double pz) {
        double dx = px < minX ? (minX - px) : (px > maxX ? (px - maxX) : 0.0);
        double dy = py < minY ? (minY - py) : (py > maxY ? (py - maxY) : 0.0);
        double dz = pz < minZ ? (minZ - pz) : (pz > maxZ ? (pz - maxZ) : 0.0);
        return dx * dx + dy * dy + dz * dz;
    }

    public static double maxDistSqToBox(
            double minX, double minY, double minZ,
            double maxX, double maxY, double maxZ,
            double px, double py, double pz) {
        double dx = Math.max(Math.abs(px - minX), Math.abs(px - maxX));
        double dy = Math.max(Math.abs(py - minY), Math.abs(py - maxY));
        double dz = Math.max(Math.abs(pz - minZ), Math.abs(pz - maxZ));
        return dx * dx + dy * dy + dz * dz;
    }

    public static void beginStaticZone() {
        staticZoneActive = true;
    }

    public static void endStaticZone() {
        staticZoneActive = false;
    }

    public static boolean isStaticZoneActive() {
        return !DISABLED && staticZoneActive;
    }

    /**
     * Exact GLSL expression computing the zoom-aware smoothstep wind fade {@code [0, 1]} matching
     * {@link #updateFrame(float, double, double, double)}. Evaluates to exact {@code 1.0f} for
     * {@code dist <= effRad - 8.0f} and exact {@code 0.0f} for {@code dist >= effRad}.
     */
    public static String glslFadeDeclarations(String distanceExpr) {
        return String.format(java.util.Locale.ROOT,
                "float siEffRad = %.1ff * clamp(abs(iris_frameData.gbufferProjection[1][1]) / %.6ff, 1.0f, %.1ff);\n"
                        + "\tfloat siWindFade = 1.0f - smoothstep(siEffRad - %.1ff, siEffRad, %s);",
                BASE_RADIUS, DEFAULT_BASE_PROJ_Y, MAX_ZOOM_FACTOR, FADE_WIDTH, distanceExpr);
    }

    public static void reset() {
        packReady = false;
        frameInitialized = false;
        staticZoneActive = false;
        currentZoomFactor = 1.0f;
        effectiveRadius = BASE_RADIUS;
        effectiveRadiusSq = (double) BASE_RADIUS * (double) BASE_RADIUS;
    }
}
