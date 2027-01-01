package dev.sodiumintel;

import net.caffeinemc.mods.sodium.client.gpu.device.batch.MultiDrawBatch;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;

/**
 * Per-region bridge storing the optional secondary {@code STATIC}-wind {@link MultiDrawBatch}
 * (only allocated for frontier {@code MIXED} regions) and the classified wind zone per pass.
 * Allocates zero {@code BufferArena} bytes; shares the region's existing geometry buffer.
 */
public interface RegionStaticBatchAccess {
    byte ZONE_ALL_WIND = 0;
    byte ZONE_ALL_STATIC = 1;
    byte ZONE_MIXED = 2;

    MultiDrawBatch sodiumIntel$getOrCreateStaticBatch(TerrainRenderPass pass);

    MultiDrawBatch sodiumIntel$getStaticBatch(TerrainRenderPass pass);

    void sodiumIntel$clearStaticBatch(TerrainRenderPass pass);

    byte sodiumIntel$getWindZone(int passIndex);

    void sodiumIntel$setWindZone(int passIndex, byte zone);

    int sodiumIntel$getWindGeneration(int passIndex);

    void sodiumIntel$setWindGeneration(int passIndex, int generation);
}
