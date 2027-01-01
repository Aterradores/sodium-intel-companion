package dev.sodiumintel.mixin;

import dev.sodiumintel.FaceCullingCache;
import dev.sodiumintel.FaceCullingCachePolicy;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderList;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(value = ChunkRenderList.class, remap = false)
abstract class ChunkRenderListFaceCacheMixin implements FaceCullingCache {
    @Shadow @Final private RenderRegion region;
    @Unique private boolean sodiumIntel$hasFaceKey;
    @Unique private long sodiumIntel$faceKeyX;
    @Unique private long sodiumIntel$faceKeyY;
    @Unique private long sodiumIntel$faceKeyZ;
    @Unique private int sodiumIntel$cameraX;
    @Unique private int sodiumIntel$cameraY;
    @Unique private int sodiumIntel$cameraZ;

    @Override
    public boolean sodiumIntel$updateFaceKey(int cameraX, int cameraY, int cameraZ) {
        if (sodiumIntel$hasFaceKey && cameraX == sodiumIntel$cameraX
                && cameraY == sodiumIntel$cameraY && cameraZ == sodiumIntel$cameraZ) return false;
        long x = FaceCullingCachePolicy.axisKey(cameraX, region.getChunkX(), RenderRegion.REGION_WIDTH);
        long y = FaceCullingCachePolicy.axisKey(cameraY, region.getChunkY(), RenderRegion.REGION_HEIGHT);
        long z = FaceCullingCachePolicy.axisKey(cameraZ, region.getChunkZ(), RenderRegion.REGION_LENGTH);
        boolean changed = !sodiumIntel$hasFaceKey || x != sodiumIntel$faceKeyX
                || y != sodiumIntel$faceKeyY || z != sodiumIntel$faceKeyZ;
        sodiumIntel$hasFaceKey = true;
        sodiumIntel$faceKeyX = x;
        sodiumIntel$faceKeyY = y;
        sodiumIntel$faceKeyZ = z;
        sodiumIntel$cameraX = cameraX;
        sodiumIntel$cameraY = cameraY;
        sodiumIntel$cameraZ = cameraZ;
        return changed;
    }
}
