package dev.sodiumintel.test;

import dev.sodiumintel.FaceCullingCache;
import net.caffeinemc.mods.sodium.client.render.chunk.lists.ChunkRenderList;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegion;

/** Checks state on real transformed lists without changing the world camera or submitting a draw. */
final class FaceCullingCacheChecks {
    private FaceCullingCacheChecks() {
    }

    static void verifyMarginChangesAndIndependentLists() {
        var negativeRegion = new RenderRegion(-1, 0, 0, null);
        var positiveRegion = new RenderRegion(0, 0, 0, null);
        try {
            var regular = (FaceCullingCache) new ChunkRenderList(negativeRegion);
            var shadow = (FaceCullingCache) new ChunkRenderList(negativeRegion);
            if (!regular.sodiumIntel$updateFaceKey(0, 0, 0)
                    || !shadow.sodiumIntel$updateFaceKey(0, 0, 0)) {
                throw new AssertionError("New lists must initialize independent face keys");
            }
            if (regular.sodiumIntel$updateFaceKey(2, 0, 0)
                    || !regular.sodiumIntel$updateFaceKey(3, 0, 0)
                    || shadow.sodiumIntel$updateFaceKey(0, 0, 0)
                    || !regular.sodiumIntel$updateFaceKey(0, 0, 0)) {
                throw new AssertionError("A face-margin crossing must invalidate only the corresponding list key");
            }
            var positive = (FaceCullingCache) new ChunkRenderList(positiveRegion);
            positive.sodiumIntel$updateFaceKey(0, 0, 0);
            if (positive.sodiumIntel$updateFaceKey(3, 0, 0)) {
                throw new AssertionError("A margin outside this region must not invalidate its batches");
            }
            positive.sodiumIntel$updateFaceKey(13, 0, 0);
            if (!positive.sodiumIntel$updateFaceKey(14, 0, 0)
                    || positive.sodiumIntel$updateFaceKey(18, 0, 0)
                    || !positive.sodiumIntel$updateFaceKey(13, 0, 0)
                    || positive.sodiumIntel$updateFaceKey(13, 0, 0)) {
                throw new AssertionError("Positive face-margin changes must work in both movement directions");
            }
        } finally {
            negativeRegion.delete();
            positiveRegion.delete();
        }
    }
}
