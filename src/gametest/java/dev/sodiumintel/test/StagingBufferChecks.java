package dev.sodiumintel.test;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import it.unimi.dsi.fastutil.PriorityQueue;
import it.unimi.dsi.fastutil.objects.ObjectArrayFIFOQueue;
import net.caffeinemc.mods.sodium.client.gpu.arena.staging.MappedStagingBuffer;

import java.util.List;

final class StagingBufferChecks {
    private StagingBufferChecks() {
    }

    /** Exercises the transformed Sodium method, without submitting a GPU command. */
    static void verifySingleCopyConsolidation() {
        try {
            Class<?> copyType = Class.forName(MappedStagingBuffer.class.getName() + "$CopyCommand");
            var constructor = copyType.getDeclaredConstructor(GpuBuffer.class, long.class, long.class, long.class);
            constructor.setAccessible(true);
            Object command = constructor.newInstance(null, 16L, 48L, 128L);
            PriorityQueue<Object> queue = new ObjectArrayFIFOQueue<>();
            queue.enqueue(command);

            var consolidate = MappedStagingBuffer.class.getDeclaredMethod("consolidateCopies", PriorityQueue.class);
            consolidate.setAccessible(true);
            List<?> result = (List<?>) consolidate.invoke(null, queue);
            if (!queue.isEmpty() || result.size() != 1 || result.getFirst() != command) {
                throw new AssertionError("Single staging copy should be consumed without cloning its command");
            }
            assertLong(copyType, command, "readOffset", 16L);
            assertLong(copyType, command, "writeOffset", 48L);
            assertLong(copyType, command, "bytes", 128L);
            var buffer = copyType.getDeclaredField("buffer");
            buffer.setAccessible(true);
            if (buffer.get(command) != null) throw new AssertionError("Consolidation changed the destination buffer");
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("Could not verify Sodium single-copy consolidation", error);
        }
    }

    private static void assertLong(Class<?> owner, Object instance, String name, long expected)
            throws ReflectiveOperationException {
        var field = owner.getDeclaredField(name);
        field.setAccessible(true);
        if (field.getLong(instance) != expected) throw new AssertionError("Consolidation changed " + name);
    }
}
