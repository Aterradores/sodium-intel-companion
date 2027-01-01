package dev.sodiumintel;

import com.mojang.renderpearl.api.device.GpuDevice;

/** Device which created a mapped staging allocation. */
public interface StagingBufferOwner {
    GpuDevice sodiumIntel$ownerDevice();
}
