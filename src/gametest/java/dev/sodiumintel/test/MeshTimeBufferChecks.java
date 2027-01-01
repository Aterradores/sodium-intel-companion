package dev.sodiumintel.test;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import dev.sodiumintel.MeshTimeBufferPolicy;
import net.caffeinemc.mods.sodium.client.render.chunk.UniformBufferManager;
import net.minecraft.client.Minecraft;

import java.nio.ByteOrder;
import java.util.concurrent.TimeUnit;

/** Exercises the transformed resize and real GPU copy without risking an unchecked write. */
final class MeshTimeBufferChecks {
    private MeshTimeBufferChecks() {
    }

    static void verifyJumpResizeAndPreservedData(Minecraft client) {
        var manager = new UniformBufferManager(client.level, 1);
        try {
            long oldSize = manager.getSectionTimeInfo().size();
            int regionIndex = Math.toIntExact(oldSize / MeshTimeBufferPolicy.BYTES_PER_REGION * 3);
            long requiredBytes = ((long) regionIndex + 1) * MeshTimeBufferPolicy.BYTES_PER_REGION;
            if (requiredBytes <= oldSize * 2) {
                throw new AssertionError("Test must reproduce a region jump beyond ordinary doubling");
            }

            int oldValue = 0x12345678;
            int newValue = 0x76543210;
            manager.writeMeshTimes(0, 0, oldValue);

            // Resize explicitly and check capacity BEFORE attempting the historically unsafe write.
            manager.resizeIfNeeded(regionIndex);
            var resized = manager.getSectionTimeInfo();
            if (resized.size() < requiredBytes) {
                throw new AssertionError("Section-time resize omitted the region being addressed");
            }
            manager.writeMeshTimes(regionIndex, 255, newValue);
            long lastOffset = requiredBytes - Integer.BYTES;

            var device = RenderSystem.getDevice();
            try (var readback = device.createBuffer(() -> "Intel section-time resize test readback",
                    GpuBuffer.USAGE_COPY_DST | GpuBuffer.USAGE_MAP_READ, 2L * Integer.BYTES)) {
                var encoder = device.createCommandEncoder();
                encoder.copyToBuffer(resized.slice(0, Integer.BYTES), readback.slice(0, Integer.BYTES));
                encoder.copyToBuffer(resized.slice(lastOffset, Integer.BYTES),
                        readback.slice(Integer.BYTES, Integer.BYTES));
                try (var fence = encoder.createFence()) {
                    encoder.submit();
                    if (!fence.awaitCompletion(TimeUnit.SECONDS.toNanos(5))) {
                        throw new AssertionError("GPU did not complete the section-time resize readback");
                    }
                    try (var mapped = readback.map(true, false)) {
                        var data = mapped.data().order(ByteOrder.nativeOrder());
                        if (data.getInt(0) != oldValue || data.getInt(Integer.BYTES) != newValue) {
                            throw new AssertionError("Section-time resize failed to preserve old and newly written data");
                        }
                    }
                }
            }
        } finally {
            manager.delete();
        }
    }
}
