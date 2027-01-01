package dev.sodiumintel;

/** Per-render-list state, so Iris regular and shadow lists cannot overwrite each other's keys. */
public interface FaceCullingCache {
    boolean sodiumIntel$updateFaceKey(int cameraX, int cameraY, int cameraZ);
}
