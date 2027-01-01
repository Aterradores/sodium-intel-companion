package dev.sodiumintel;

import java.util.Map;

/** The eight destinations written by Iris 1.12.3 CommonUniforms.writeDrawUniforms. */
public interface DrawUniformPlan {
    int ATLAS = 1, ENTITY = 2, ALPHA = 4, REFERENCE = 8, STAGE = 16, ID = 32, SIZE = 64, BLEND = 128;
    int ALL = 255;

    int sodiumIntel$drawMask();
    java.nio.ByteBuffer sodiumIntel$auditData();

    static int mask(Map<String, ?> storage) {
        if (storage == null) return ALL;
        return (storage.get("atlasSize") != null ? ATLAS : 0)
                | (storage.get("entityId") != null ? ENTITY : 0)
                | (storage.get("iris_currentAlphaTest") != null ? ALPHA : 0)
                | (storage.get("alphaTestRef") != null ? REFERENCE : 0)
                | (storage.get("renderStage") != null ? STAGE : 0)
                | (storage.get("gtextureId") != null ? ID : 0)
                | (storage.get("gtextureSize") != null ? SIZE : 0)
                | (storage.get("blendFunc") != null ? BLEND : 0);
    }
}
