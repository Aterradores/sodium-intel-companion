package dev.sodiumintel.test;

import com.sun.management.ThreadMXBean;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

/** Test client only. Read HotSpot's existing counters twice, outside the measured frame intervals. */
final class AllocationProbe {
    private final ThreadMXBean bean;
    private final long[] cullThreads;
    private long renderStart, cullStart, renderEnd, cullEnd;

    static AllocationProbe open() {
        if (ManagementFactory.getThreadMXBean() instanceof ThreadMXBean bean
                && bean.isThreadAllocatedMemorySupported() && bean.isThreadAllocatedMemoryEnabled()) {
            return new AllocationProbe(bean);
        }
        return null;
    }

    private AllocationProbe(ThreadMXBean bean) {
        this.bean = bean;
        cullThreads = Arrays.stream(bean.getThreadInfo(bean.getAllThreadIds()))
                .filter(t -> t != null && t.getThreadName().equals("Sodium Async Cull Thread"))
                .mapToLong(ThreadInfo::getThreadId).toArray();
    }

    private long cull() {
        if (cullThreads.length == 0) return -1;
        long sum = 0;
        for (long id : cullThreads) {
            long bytes = bean.getThreadAllocatedBytes(id);
            if (bytes < 0) return -1;
            sum += bytes;
        }
        return sum;
    }

    void start() {
        cullStart = cull();
        renderStart = bean.getCurrentThreadAllocatedBytes();
    }

    void finish() {
        renderEnd = bean.getCurrentThreadAllocatedBytes();
        cullEnd = cull();
    }

    void write(Path dir) throws IOException {
        if (renderStart < 0 || renderEnd < renderStart) return;
        String cullBytes = cullStart < 0 || cullEnd < cullStart ? "" : Long.toString(cullEnd - cullStart);
        Files.writeString(dir.resolve("allocations.csv"), "render_bytes,cull_threads,cull_bytes\n"
                + (renderEnd - renderStart) + "," + cullThreads.length + "," + cullBytes + "\n");
    }
}
