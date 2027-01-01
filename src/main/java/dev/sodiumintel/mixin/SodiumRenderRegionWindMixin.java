package dev.sodiumintel.mixin;

import dev.sodiumintel.RegionStaticBatchAccess;
import net.caffeinemc.mods.sodium.client.gpu.device.batch.MultiDrawBatch;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.DefaultTerrainRenderPasses;
import net.caffeinemc.mods.sodium.client.render.chunk.terrain.TerrainRenderPass;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Stores a lazy secondary {@link MultiDrawBatch} per {@link TerrainRenderPass} on frontier
 * {@link RenderRegion}s for {@code WindPausePolicy} hardware pipeline switching.
 * Shares the region's existing geometry {@code BufferArena} (0 extra UMA geometry bytes).
 */
@Mixin(value = RenderRegion.class, remap = false)
abstract class SodiumRenderRegionWindMixin implements RegionStaticBatchAccess {
    @Unique private MultiDrawBatch[] sodiumIntel$staticBatches;
    @Unique private final byte[] sodiumIntel$windZones = new byte[DefaultTerrainRenderPasses.ALL.length];
    @Unique private final int[] sodiumIntel$windGens = new int[DefaultTerrainRenderPasses.ALL.length];

    @Override
    public MultiDrawBatch sodiumIntel$getOrCreateStaticBatch(TerrainRenderPass pass) {
        int idx = DefaultTerrainRenderPasses.getPassIndex(pass);
        if (this.sodiumIntel$staticBatches == null) {
            this.sodiumIntel$staticBatches = new MultiDrawBatch[DefaultTerrainRenderPasses.ALL.length];
        }
        MultiDrawBatch batch = this.sodiumIntel$staticBatches[idx];
        if (batch == null) {
            // Up to REGION_SIZE (256) sections * 7 facing slices = 1792 draw commands max per region
            batch = MultiDrawBatch.newBatch(RenderRegion.REGION_SIZE * 7);
            this.sodiumIntel$staticBatches[idx] = batch;
        }
        return batch;
    }

    @Override
    public MultiDrawBatch sodiumIntel$getStaticBatch(TerrainRenderPass pass) {
        if (this.sodiumIntel$staticBatches == null) return null;
        return this.sodiumIntel$staticBatches[DefaultTerrainRenderPasses.getPassIndex(pass)];
    }

    @Override
    public void sodiumIntel$clearStaticBatch(TerrainRenderPass pass) {
        if (this.sodiumIntel$staticBatches == null) return;
        MultiDrawBatch batch = this.sodiumIntel$staticBatches[DefaultTerrainRenderPasses.getPassIndex(pass)];
        if (batch != null) {
            batch.clear();
        }
    }

    @Override
    public byte sodiumIntel$getWindZone(int passIndex) {
        return this.sodiumIntel$windZones[passIndex];
    }

    @Override
    public void sodiumIntel$setWindZone(int passIndex, byte zone) {
        this.sodiumIntel$windZones[passIndex] = zone;
    }

    @Override
    public int sodiumIntel$getWindGeneration(int passIndex) {
        return this.sodiumIntel$windGens[passIndex];
    }

    @Override
    public void sodiumIntel$setWindGeneration(int passIndex, int generation) {
        this.sodiumIntel$windGens[passIndex] = generation;
    }

    @Inject(method = "clearAllCachedBatches", at = @At("TAIL"), require = 1)
    private void sodiumIntel$clearAllStaticBatches(CallbackInfo ci) {
        if (this.sodiumIntel$staticBatches != null) {
            for (MultiDrawBatch batch : this.sodiumIntel$staticBatches) {
                if (batch != null) batch.clear();
            }
        }
    }

    @Inject(method = "clearCachedBatchFor", at = @At("TAIL"), require = 1)
    private void sodiumIntel$clearStaticBatchFor(TerrainRenderPass pass, CallbackInfo ci) {
        sodiumIntel$clearStaticBatch(pass);
    }

    @Inject(method = "delete", at = @At("TAIL"), require = 1)
    private void sodiumIntel$deleteStaticBatches(CallbackInfo ci) {
        if (this.sodiumIntel$staticBatches != null) {
            for (int i = 0; i < this.sodiumIntel$staticBatches.length; i++) {
                MultiDrawBatch batch = this.sodiumIntel$staticBatches[i];
                if (batch != null) {
                    batch.delete();
                    this.sodiumIntel$staticBatches[i] = null;
                }
            }
        }
    }
}
