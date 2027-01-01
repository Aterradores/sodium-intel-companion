package dev.sodiumintel.test;

import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.MeshBufferPolicy;
import net.caffeinemc.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.ChunkBuildBuffers;
import net.caffeinemc.mods.sodium.client.render.chunk.compile.buffers.BakedChunkModelBuilder;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.builder.ChunkMeshBufferBuilder;
import net.caffeinemc.mods.sodium.client.render.chunk.vertex.format.ChunkMeshFormats;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Map;

/** Runs on the client thread, against Sodium's transformed classes and active vertex format. */
final class MeshBufferChecks {
    private MeshBufferChecks() {
    }

    static void verifyInitialCapacityAndGrowth() {
        var format = ChunkMeshFormats.getCurrent();
        var buffers = new ChunkBuildBuffers(format);
        try {
            int expected = MeshBufferPolicy.initialVertexCapacity(131_072, IntelCompanion.terrainMemory());
            Map<?, ?> builders = readField(ChunkBuildBuffers.class, buffers, "builders", Map.class);
            if (builders.isEmpty()) throw new AssertionError("No terrain scratch builders were created");
            ChunkMeshBufferBuilder first = null;
            int verified = 0;
            for (Object value : builders.values()) {
                var builder = (BakedChunkModelBuilder) value;
                for (var facing : ModelQuadFacing.VALUES) {
                    var vertices = builder.getVertexBuffer(facing);
                    int initial = readField(ChunkMeshBufferBuilder.class, vertices, "initialCapacity", Integer.class);
                    if (initial != expected) {
                        throw new AssertionError("Transformed mesh scratch capacity: expected " + expected + ", got " + initial);
                    }
                    if (first == null) first = vertices;
                    verified++;
                }
            }
            if (verified != builders.size() * ModelQuadFacing.COUNT) {
                throw new AssertionError("Not all terrain passes and directions were checked");
            }
            verifyRealGrowth(first, expected, format.getVertexFormat().getVertexSize());
        } finally {
            buffers.destroy();
        }
    }

    private static void verifyRealGrowth(ChunkMeshBufferBuilder vertices, int initialCapacity, int stride) {
        vertices.start(0);
        int usedVertices = initialCapacity - 4;
        long usedBytes = Math.multiplyExact((long) usedVertices, stride);
        if (usedBytes <= 1 || usedBytes > Integer.MAX_VALUE) {
            throw new AssertionError("Unexpected active mesh vertex format size");
        }
        var initial = readField(ChunkMeshBufferBuilder.class, vertices, "buffer", MemorySegment.class);
        initial.set(ValueLayout.JAVA_BYTE, 0, (byte) 0x35);
        initial.set(ValueLayout.JAVA_BYTE, usedBytes - 1, (byte) 0x6a);
        try {
            var count = ChunkMeshBufferBuilder.class.getDeclaredField("vertexCount");
            count.setAccessible(true);
            count.setInt(vertices, usedVertices);
            var ensureCapacity = ChunkMeshBufferBuilder.class.getDeclaredMethod("ensureCapacity", int.class);
            ensureCapacity.setAccessible(true);
            // Exercise Sodium's actual grow/reallocate path beyond the new initial allocation.
            ensureCapacity.invoke(vertices, 8);
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("Could not exercise Sodium mesh scratch growth", error);
        }
        int grownCapacity = readField(ChunkMeshBufferBuilder.class, vertices, "vertexCapacity", Integer.class);
        int actualStride = readField(ChunkMeshBufferBuilder.class, vertices, "stride", Integer.class);
        var grown = readField(ChunkMeshBufferBuilder.class, vertices, "buffer", MemorySegment.class);
        if (grownCapacity <= initialCapacity || grownCapacity < usedVertices + 8
                || actualStride != stride || grown.byteSize() != (long) grownCapacity * stride) {
            throw new AssertionError("Mesh scratch growth changed capacity or active vertex format incorrectly");
        }
        var slice = vertices.slice();
        if (vertices.count() != usedVertices || slice.remaining() != usedBytes
                || slice.get(0) != (byte) 0x35 || slice.get((int) usedBytes - 1) != (byte) 0x6a) {
            throw new AssertionError("Mesh scratch growth did not preserve vertex data and slice length");
        }
    }

    private static <T> T readField(Class<?> owner, Object instance, String name, Class<T> type) {
        try {
            var field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return type.cast(field.get(instance));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("Could not read Sodium mesh scratch state " + name, error);
        }
    }
}
