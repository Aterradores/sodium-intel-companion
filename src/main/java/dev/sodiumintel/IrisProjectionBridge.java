package dev.sodiumintel;

import net.irisshaders.iris.uniforms.CapturedRenderingState;
import org.joml.Matrix4fc;

/**
 * Isolated Iris bridge so {@code CapturedRenderingState} is only loaded when Iris is active
 * ({@link WindPausePolicy#isPackReady()} is true).
 */
public final class IrisProjectionBridge {
    private IrisProjectionBridge() {}

    public static float currentProjectionM11() {
        Matrix4fc proj = CapturedRenderingState.INSTANCE.getGbufferProjection();
        return proj != null ? proj.m11() : WindPausePolicy.DEFAULT_BASE_PROJ_Y;
    }
}
