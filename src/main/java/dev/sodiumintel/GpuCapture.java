package dev.sodiumintel;

import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.*;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.LongBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.lwjgl.vulkan.VK10.*;

/** Render-thread only for recording/retirement. The encoder owns its timeline. This object owns only its query pool. */
public final class GpuCapture {
    public static final boolean ENABLED = Boolean.getBoolean("sodiumintel.gpu");
    static final int COUNT = 12, WIDTH = 64;
    static final int INIT_COUNT = 6, INIT_WIDTH = 2;
    static final int MAX_PENDING_EXPORTS = 4;
    private static final boolean DETAIL = Boolean.getBoolean("sodiumintel.gpu.detail");
    private static final boolean INIT_ENABLED = Boolean.getBoolean("sodiumintel.gpu.init");
    private static final String MODE = System.getProperty("sodiumintel.gpu.mode", DETAIL ? "full" : "basic");
    private static final boolean MEMORY = MODE.equals("full") || MODE.equals("memory");
    private static final boolean SYNC = MODE.equals("full") || MODE.equals("stalls") || MEMORY;

    private static final AtomicLong CAPTURE_SEQ = new AtomicLong();
    private static final Object EXPORT_LOCK = new Object();
    private static final ArrayDeque<ExportJob> EXPORT_QUEUE = new ArrayDeque<>(MAX_PENDING_EXPORTS);
    private static boolean exportWorkerActive;
    private static long rejectedExports;
    private static long completedExports;
    static volatile ExportHook testExportOverride;

    private static int auto = Integer.getInteger("sodiumintel.gpu.autoSeconds", 0);
    private static volatile Run run;
    private static GpuCapture owner;
    private static GpuCapture lastDestroyedOwner;
    private static long bytes;
    private static volatile String status = "Idle";

    private final Object deviceKey;
    private final VkDevice vk;
    private final long queueAddress;
    private final Dispatch dispatch;
    private final Slot[] slots = new Slot[COUNT];
    private final Slot[] initSlots;
    private final int family, bits;
    private final float period;
    private final boolean trackInit;
    private final boolean detailEnabled;
    private final boolean syncEnabled;
    private long pool;
    private Slot recording;
    private Slot recordingInit;
    private int cursor;
    private int initCursor;
    private long scopeSeq;
    private long lastRun;
    private long sending, waitId;
    private long lastKnownSubmitId;
    private long completedId;
    private boolean nativeSubmitEntered;
    private boolean closing, idle, failed, deviceLost;
    int destroyedPools, unreleasedPools, abandonedSlots;

    interface Dispatch {
        long createQueryPool(VkDevice vk, int queryCount);
        void resetQueryPool(VkCommandBuffer cmd, long pool, int firstQuery, int queryCount);
        void writeTimestamp(VkCommandBuffer cmd, int stage, long pool, int query);
        int getQueryPoolResults(VkDevice vk, long pool, int firstQuery, int queryCount, LongBuffer dst);
        void destroyQueryPool(VkDevice vk, long pool);
        default boolean validCommandDevice(VulkanDevice device, VkCommandBuffer cmd) {
            return device != null && cmd != null && cmd.getDevice() == device.vkDevice();
        }
        default long commandAddress(VkCommandBuffer cmd) {
            return cmd != null ? cmd.address() : 0L;
        }
    }

    private static final Dispatch LIVE_DISPATCH = new Dispatch() {
        @Override
        public long createQueryPool(VkDevice vk, int queryCount) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                var info = VkQueryPoolCreateInfo.calloc(stack)
                        .sType$Default()
                        .queryType(VK_QUERY_TYPE_TIMESTAMP)
                        .queryCount(queryCount);
                LongBuffer handle = stack.longs(0);
                return vkCreateQueryPool(vk, info, null, handle) == VK_SUCCESS ? handle.get(0) : 0L;
            }
        }

        @Override
        public void resetQueryPool(VkCommandBuffer cmd, long pool, int firstQuery, int queryCount) {
            vkCmdResetQueryPool(cmd, pool, firstQuery, queryCount);
        }

        @Override
        public void writeTimestamp(VkCommandBuffer cmd, int stage, long pool, int query) {
            vkCmdWriteTimestamp(cmd, stage, pool, query);
        }

        @Override
        public int getQueryPoolResults(VkDevice vk, long pool, int firstQuery, int queryCount, LongBuffer dst) {
            return vkGetQueryPoolResults(vk, pool, firstQuery, queryCount, dst, 16,
                    VK_QUERY_RESULT_64_BIT | VK_QUERY_RESULT_WITH_AVAILABILITY_BIT);
        }

        @Override
        public void destroyQueryPool(VkDevice vk, long pool) {
            vkDestroyQueryPool(vk, pool, null);
        }
    };

    public static boolean memory() { return ENABLED && MEMORY && active(); }
    public static void migration(long bytes) {
        Run r = local();
        if (ENABLED && MEMORY && r != null && !r.draining) { r.copyBytes += bytes; r.copyCount++; }
    }
    public static boolean active() { Run r = local(); return r != null && !r.draining; }
    static boolean retry(Slot s) { return ++s.retries < 4; }
    static boolean hasRoom(int used, int depth) { return used + depth + 2 <= WIDTH; }
    public static void upload(int size) {
        if (active()) bytes += size;
    }

    static int spike(long ns) {
        return ns >= 1000000000L ? 1000 : ns >= 500000000 ? 500 : ns >= 250000000 ? 250
                : ns >= 100000000 ? 100 : ns >= 50000000 ? 50 : 0;
    }

    static boolean supported(int bits, float period) {
        return bits >= 36 && bits <= 64 && Float.isFinite(period) && period > 0;
    }

    static long elapsed(long start, long end, int bits, float period, long hostWindow) {
        if (!supported(bits, period) || hostWindow < 0 || hostWindow >= Math.scalb((double) period, bits)) return -1;
        long ticks = (end - start) & (-1L >>> (64 - bits));
        if (ticks < 0) return -1;
        double ns = ticks * (double) period;
        return ns >= Long.MAX_VALUE ? -1 : Math.round(ns);
    }

    static final class Slot {
        final int first, capacity;
        final long[] cpu, ticks, tokens;
        final int[] starts, stack;
        final String[] labels;
        long id, frame, began, generation, cmdAddr;
        VkCommandBuffer cmd;
        Object cmdRef;
        int used, depth, retries;
        boolean sealed, queuedToDriver, submitted;

        Slot(int i) {
            this(i * WIDTH, WIDTH);
        }

        Slot(int first, int capacity) {
            this.first = first;
            this.capacity = capacity;
            this.cpu = new long[capacity];
            this.ticks = new long[capacity];
            this.tokens = new long[capacity];
            this.starts = new int[capacity];
            this.stack = new int[capacity];
            this.labels = new String[capacity];
        }

        void accept(long submission, int result) {
            if (sealed && id == submission) {
                queuedToDriver = true;
                if (result == VK_SUCCESS) submitted = true;
            }
        }

        boolean ready(long completed) {
            return id != 0 && sealed && submitted && id <= completed;
        }

        boolean inFlight(long completed) {
            return id != 0 && queuedToDriver && (!submitted || id > completed);
        }

        void clear() {
            id = 0;
            cmdAddr = 0;
            submitted = queuedToDriver = sealed = false;
            cmd = null;
            cmdRef = null;
            used = depth = retries = 0;
        }
    }

    static final class Run {
        final long captureId = CAPTURE_SEQ.incrementAndGet();
        final Thread thread = Thread.currentThread();
        final long began = System.nanoTime(), deadline;
        // Keep capabilities outside the event ring, even when the oldest frames expire.
        static final int LIMIT = 262144;
        static final int BLOCK = 1024;
        private static final String CSV_HEADER = "event,frame,submission,host_ns,cpu_elapsed_ns,gpu_ns,x,y";
        // Lazy blocks use seven primitive fields and one immutable label reference per row.
        final long[][] values = new long[LIMIT / BLOCK][];
        final String[][] labels = new String[LIMIT / BLOCK][];
        boolean draining;
        int drainFrames;
        long copyBytes, copyCount;
        final List<String> header = new ArrayList<>(3);
        int count, dropped, missing, errors, late;
        int scopeNoBuffer, scopeNoRoom, scopeBroken, scopeUnclosed, scopeUnmatched;
        long frame, lastFrame = began;

        Run(int seconds) { deadline = began + seconds * 1000000000L; }

        void event(String label, long f, long id, long time, long host, long gpu, long x, long y) {
            if (label.equals("device") || label.equals("clock") || label.equals("queue")) {
                header.add(label + "," + f + "," + id + "," + time + "," + host + "," + gpu + "," + x + "," + y);
                return;
            }
            int i = count++ & (LIMIT - 1), b = i / BLOCK, j = i % BLOCK;
            if (values[b] == null) {
                values[b] = new long[7 * BLOCK];
                labels[b] = new String[BLOCK];
            }
            labels[b][j] = label;
            long[] v = values[b];
            int k = j * 7;
            v[k] = f; v[k + 1] = id; v[k + 2] = time; v[k + 3] = host; v[k + 4] = gpu; v[k + 5] = x; v[k + 6] = y;
        }

        String row(int index) {
            int i = index & (LIMIT - 1), b = i / BLOCK, j = i % BLOCK, k = j * 7;
            long[] v = values[b];
            return labels[b][j] + "," + v[k] + "," + v[k + 1] + "," + v[k + 2] + "," + v[k + 3] + "," + v[k + 4] + "," + v[k + 5] + "," + v[k + 6];
        }

        static void appendRow(StringBuilder sb, String[][] lbls, long[][] vals, int index) {
            int i = index & (LIMIT - 1), b = i / BLOCK, j = i % BLOCK, k = j * 7;
            long[] v = vals[b];
            sb.append(lbls[b][j]).append(',')
              .append(v[k]).append(',')
              .append(v[k + 1]).append(',')
              .append(v[k + 2]).append(',')
              .append(v[k + 3]).append(',')
              .append(v[k + 4]).append(',')
              .append(v[k + 5]).append(',')
              .append(v[k + 6]);
        }

        List<String> snapshot() {
            int retained = Math.min(count, LIMIT);
            ArrayList<String> result = new ArrayList<>(header.size() + retained + 4);
            long now = System.nanoTime();
            result.add(CSV_HEADER);
            result.addAll(header);
            for (int i = Math.max(0, count - LIMIT); i < count; i++) result.add(row(i));
            appendFooters(result, now, frame, late, errors, missing, dropped, count,
                    scopeNoBuffer, scopeNoRoom, scopeBroken, scopeUnclosed, scopeUnmatched);
            return result;
        }

        void writeCsv(Appendable out) throws IOException {
            writeCsvData(out, header, labels, values, count, frame, late, errors, missing, dropped,
                    scopeNoBuffer, scopeNoRoom, scopeBroken, scopeUnclosed, scopeUnmatched, System.nanoTime());
        }

        ExportPayload freezeForExport(boolean live) {
            long exportNs = System.nanoTime();
            if (!live) {
                return new ExportPayload(captureId, header, labels, values, count, frame, late,
                        errors, missing, dropped, scopeNoBuffer, scopeNoRoom, scopeBroken, scopeUnclosed, scopeUnmatched, exportNs);
            }
            List<String> headerCopy = new ArrayList<>(header);
            long[][] valuesCopy = new long[LIMIT / BLOCK][];
            String[][] labelsCopy = new String[LIMIT / BLOCK][];
            int blocks = count >= LIMIT ? (LIMIT / BLOCK) : ((count + BLOCK - 1) / BLOCK);
            for (int b = 0; b < blocks; b++) {
                if (values[b] != null) {
                    valuesCopy[b] = values[b].clone();
                    labelsCopy[b] = labels[b].clone();
                }
            }
            return new ExportPayload(captureId, headerCopy, labelsCopy, valuesCopy, count, frame, late,
                    errors, missing, dropped, scopeNoBuffer, scopeNoRoom, scopeBroken, scopeUnclosed, scopeUnmatched, exportNs);
        }

        private static void appendFooters(List<String> out, long now, long frame, int late, int errors, int missing,
                                          int dropped, int count, int scopeNoBuffer, int scopeNoRoom,
                                          int scopeBroken, int scopeUnclosed, int scopeUnmatched) {
            if ((scopeNoBuffer | scopeNoRoom | scopeBroken | scopeUnclosed | scopeUnmatched) != 0) {
                out.add("scope_skip," + frame + ",0," + now + ",-1,-1," + scopeNoBuffer + "," + scopeNoRoom);
                out.add("scope_break," + frame + ",0," + now + ",-1,-1," + scopeBroken + "," + (scopeUnclosed + scopeUnmatched));
            }
            out.add("late," + frame + ",0," + now + ",-1,-1," + late + ",0");
            out.add("counters," + frame + ",0," + now + "," + errors + "," + missing + "," + dropped + "," + Math.max(0, count - LIMIT));
        }

        static void writeCsvData(Appendable out, List<String> hdr, String[][] lbls, long[][] vals,
                                 int cnt, long frm, int lt, int err, int miss, int drop,
                                 int scNoBuf, int scNoRoom, int scBroken, int scUnclosed, int scUnmatched,
                                 long footerNs) throws IOException {
            StringBuilder sb = new StringBuilder(160);
            out.append(CSV_HEADER).append('\n');
            for (int h = 0; h < hdr.size(); h++) {
                out.append(hdr.get(h)).append('\n');
            }
            for (int i = Math.max(0, cnt - LIMIT); i < cnt; i++) {
                sb.setLength(0);
                appendRow(sb, lbls, vals, i);
                sb.append('\n');
                out.append(sb);
            }
            if ((scNoBuf | scNoRoom | scBroken | scUnclosed | scUnmatched) != 0) {
                out.append("scope_skip,").append(Long.toString(frm)).append(",0,").append(Long.toString(footerNs))
                   .append(",-1,-1,").append(Integer.toString(scNoBuf)).append(',').append(Integer.toString(scNoRoom)).append('\n');
                out.append("scope_break,").append(Long.toString(frm)).append(",0,").append(Long.toString(footerNs))
                   .append(",-1,-1,").append(Integer.toString(scBroken)).append(',').append(Integer.toString(scUnclosed + scUnmatched)).append('\n');
            }
            out.append("late,").append(Long.toString(frm)).append(",0,").append(Long.toString(footerNs))
               .append(",-1,-1,").append(Integer.toString(lt)).append(",0\n");
            out.append("counters,").append(Long.toString(frm)).append(",0,").append(Long.toString(footerNs)).append(',')
               .append(Integer.toString(err)).append(',').append(Integer.toString(miss)).append(',')
               .append(Integer.toString(drop)).append(',').append(Integer.toString(Math.max(0, cnt - LIMIT))).append('\n');
        }
    }

    static final class ExportPayload {
        final long captureId;
        final List<String> header;
        final String[][] labels;
        final long[][] values;
        final int count, late, errors, missing, dropped;
        final int scopeNoBuffer, scopeNoRoom, scopeBroken, scopeUnclosed, scopeUnmatched;
        final long frame, footerNs;

        ExportPayload(long captureId, List<String> header, String[][] labels, long[][] values,
                      int count, long frame, int late, int errors, int missing, int dropped,
                      int scopeNoBuffer, int scopeNoRoom, int scopeBroken, int scopeUnclosed, int scopeUnmatched,
                      long footerNs) {
            this.captureId = captureId;
            this.header = header;
            this.labels = labels;
            this.values = values;
            this.count = count;
            this.frame = frame;
            this.late = late;
            this.errors = errors;
            this.missing = missing;
            this.dropped = dropped;
            this.scopeNoBuffer = scopeNoBuffer;
            this.scopeNoRoom = scopeNoRoom;
            this.scopeBroken = scopeBroken;
            this.scopeUnclosed = scopeUnclosed;
            this.scopeUnmatched = scopeUnmatched;
            this.footerNs = footerNs;
        }

        void writeTo(Appendable out) throws IOException {
            Run.writeCsvData(out, header, labels, values, count, frame, late, errors, missing, dropped,
                    scopeNoBuffer, scopeNoRoom, scopeBroken, scopeUnclosed, scopeUnmatched, footerNs);
        }
    }

    record ExportJob(long captureId, Path path, ExportPayload payload, ExportHook hook) {}

    @FunctionalInterface
    interface ExportHook {
        void write(Path path, ExportPayload payload) throws Exception;
    }

    private static final ExportHook DEFAULT_EXPORT_HOOK = (path, payload) -> {
        Files.createDirectories(path.getParent());
        try (BufferedWriter writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW)) {
            payload.writeTo(writer);
        }
    };

    private static Run local() {
        Run r = run;
        return r != null && r.thread == Thread.currentThread() ? r : null;
    }

    private static Path defaultExportPath(long captureId) {
        Path base = Paths.get("sodium-intel-gpu");
        try {
            var loader = FabricLoader.getInstance();
            if (loader != null) base = loader.getGameDir().resolve("sodium-intel-gpu");
        } catch (RuntimeException ignored) {}
        return base.resolve(String.format(Locale.ROOT, "capture-%04d-%s.csv", captureId, UUID.randomUUID()));
    }

    private static boolean save(Run r) {
        ExportHook hook = testExportOverride != null ? testExportOverride : DEFAULT_EXPORT_HOOK;
        return enqueueExport(r, defaultExportPath(r.captureId), hook);
    }

    static boolean enqueueExport(Run r, Path path, ExportHook hook) {
        boolean live = (run == r);
        ExportPayload payload = r.freezeForExport(live);
        boolean startWorker = false;
        synchronized (EXPORT_LOCK) {
            if (EXPORT_QUEUE.size() >= MAX_PENDING_EXPORTS) {
                rejectedExports++;
                status = "Export rejected (queue full) capture=#" + r.captureId + " rejected=" + rejectedExports;
                return false;
            }
            EXPORT_QUEUE.addLast(new ExportJob(r.captureId, path, payload, hook));
            if (!exportWorkerActive) {
                exportWorkerActive = true;
                startWorker = true;
                status = "Writing capture=#" + r.captureId + " " + path;
            } else {
                status = "Queued capture=#" + r.captureId + " pending=" + EXPORT_QUEUE.size();
            }
        }
        if (startWorker) {
            Thread.ofPlatform().daemon(false).name("Companion GPU CSV").start(GpuCapture::drainExports);
        }
        return true;
    }

    private static void drainExports() {
        while (true) {
            ExportJob job;
            synchronized (EXPORT_LOCK) {
                job = EXPORT_QUEUE.pollFirst();
                if (job == null) {
                    exportWorkerActive = false;
                    return;
                }
                status = "Writing capture=#" + job.captureId() + " " + job.path();
            }
            try {
                job.hook().write(job.path(), job.payload());
                synchronized (EXPORT_LOCK) {
                    completedExports++;
                    if (EXPORT_QUEUE.isEmpty()) {
                        status = "Saved capture=#" + job.captureId() + " " + job.path();
                    }
                }
            } catch (Exception e) {
                synchronized (EXPORT_LOCK) {
                    status = "Export failed capture=#" + job.captureId() + ": " + e;
                }
            }
        }
    }

    static long rejectedExportsCount() {
        synchronized (EXPORT_LOCK) { return rejectedExports; }
    }

    static long completedExportsCount() {
        synchronized (EXPORT_LOCK) { return completedExports; }
    }

    static boolean isExportQueueFull() {
        synchronized (EXPORT_LOCK) { return EXPORT_QUEUE.size() >= MAX_PENDING_EXPORTS; }
    }

    static boolean pending(Slot s, long generation) {
        return s.id != 0 && s.generation == generation;
    }

    public static void stop() {
        Run r = local();
        if (r == null) return;
        r.draining = true;
        completeDrain(r);
    }

    private static void completeDrain(Run r) {
        if (owner != null && !owner.failed && r.drainFrames < 12) {
            for (Slot s : owner.slots) if (pending(s, r.began)) return;
            if (owner.initSlots != null) for (Slot s : owner.initSlots) if (pending(s, r.began)) return;
        }
        finish();
    }

    public static void finish() {
        Run r = local();
        if (r == null) return;
        if (owner != null) {
            for (Slot s : owner.slots) if (s.id != 0 && s.generation == r.began) r.missing++;
            if (owner.initSlots != null) for (Slot s : owner.initSlots) if (s.id != 0 && s.generation == r.began) r.missing++;
        }
        run = null;
        bytes = 0;
        save(r);
    }

    public static int command(FabricClientCommandSource source, String op, int seconds) {
        if (!ENABLED) { source.sendFeedback(Component.literal("Launch with -Dsodiumintel.gpu=true")); return 0; }
        if (op.equals("start") && run == null) {
            if (isExportQueueFull()) {
                source.sendFeedback(Component.literal("Export queue full (" + MAX_PENDING_EXPORTS + "); wait for pending CSV writes"));
                return 0;
            }
            auto = 0;
            run = new Run(seconds);
        } else if (op.equals("stop")) stop();
        else if (op.equals("report") && local() != null) save(local());
        Run r = local();
        source.sendFeedback(Component.literal(r == null ? status
                : "GPU capture=#" + r.captureId + " frames=" + r.frame + " skipped=" + r.dropped + " errors=" + r.errors + " " + status));
        return 1;
    }

    public static void frame(long ns) {
        if (run == null && auto > 0 && !isExportQueueFull()) {
            var client = Minecraft.getInstance();
            if (client.level != null && client.gui.overlay() == null && client.gui.screen() == null) {
                run = new Run(Math.min(auto, 240));
                auto = 0;
            }
        }
        Run r = local();
        if (r == null) return;
        long now = System.nanoTime();
        if (r.draining) { r.drainFrames++; completeDrain(r); return; }
        r.event("frame", r.frame++, 0, now, ns, -1, spike(ns), now - r.lastFrame);
        if (bytes > 0) r.event("staging", r.frame - 1, 0, now, -1, -1, bytes, 0);
        bytes = 0;
        r.lastFrame = now;
        if (now >= r.deadline) stop();
    }

    private GpuCapture(VulkanDevice device) {
        this.deviceKey = device;
        this.vk = device.vkDevice();
        this.queueAddress = device.graphicsQueue().vkQueue().address();
        this.dispatch = LIVE_DISPATCH;
        this.family = device.graphicsQueue().queueFamilyIndex();
        this.trackInit = INIT_ENABLED;
        this.detailEnabled = DETAIL;
        this.syncEnabled = SYNC;
        for (int i = 0; i < COUNT; i++) slots[i] = new Slot(i);
        if (trackInit) {
            initSlots = new Slot[INIT_COUNT];
            for (int i = 0; i < INIT_COUNT; i++) initSlots[i] = new Slot(COUNT * WIDTH + i * INIT_WIDTH, INIT_WIDTH);
        } else {
            initSlots = null;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPhysicalDevice pd = vk.getPhysicalDevice();
            var count = stack.ints(0);
            vkGetPhysicalDeviceQueueFamilyProperties(pd, count, null);
            var families = VkQueueFamilyProperties.calloc(count.get(0), stack);
            vkGetPhysicalDeviceQueueFamilyProperties(pd, count, families);
            bits = families.get(family).timestampValidBits();
            var properties = VkPhysicalDeviceProperties.malloc(stack);
            vkGetPhysicalDeviceProperties(pd, properties);
            period = properties.limits().timestampPeriod();
            if (!supported(bits, period) || (families.get(family).queueFlags() & VK_QUEUE_GRAPHICS_BIT) == 0) return;
            int totalQueries = COUNT * WIDTH + (trackInit ? INIT_COUNT * INIT_WIDTH : 0);
            pool = dispatch.createQueryPool(vk, totalQueries);
        }
    }

    GpuCapture(Object deviceKey, VkDevice vk, long queueAddress, int family, int bits, float period, boolean trackInit, Dispatch dispatch) {
        this(deviceKey, vk, queueAddress, family, bits, period, trackInit, true, true, dispatch);
    }

    GpuCapture(Object deviceKey, VkDevice vk, long queueAddress, int family, int bits, float period,
               boolean trackInit, boolean detailEnabled, boolean syncEnabled, Dispatch dispatch) {
        this.deviceKey = deviceKey;
        this.vk = vk;
        this.queueAddress = queueAddress;
        this.family = family;
        this.bits = bits;
        this.period = period;
        this.trackInit = trackInit;
        this.detailEnabled = detailEnabled;
        this.syncEnabled = syncEnabled;
        this.dispatch = Objects.requireNonNull(dispatch);
        for (int i = 0; i < COUNT; i++) slots[i] = new Slot(i);
        if (trackInit) {
            initSlots = new Slot[INIT_COUNT];
            for (int i = 0; i < INIT_COUNT; i++) initSlots[i] = new Slot(COUNT * WIDTH + i * INIT_WIDTH, INIT_WIDTH);
        } else {
            initSlots = null;
        }
        if (supported(bits, period)) {
            int totalQueries = COUNT * WIDTH + (trackInit ? INIT_COUNT * INIT_WIDTH : 0);
            pool = dispatch.createQueryPool(vk, totalQueries);
        }
    }

    private Slot allocateSlot(Slot[] ring, boolean initRing) {
        int len = ring.length;
        int start = initRing ? initCursor : cursor;
        for (int n = 0; n < len; n++) {
            int idx = (start + n) % len;
            if (ring[idx].id == 0) {
                if (initRing) initCursor = (idx + 1) % len;
                else cursor = (idx + 1) % len;
                return ring[idx];
            }
        }
        return null;
    }

    private void reclaimNeverSubmittedSlots(long currentId) {
        // A slot that was never handed to vkQueueSubmit2KHR (queuedToDriver == false) and belongs to an earlier
        // submission ID whose command pool generation has already completed on the timeline cannot ever execute.
        reclaimRing(slots, currentId);
        if (initSlots != null) reclaimRing(initSlots, currentId);
    }

    private void reclaimRing(Slot[] ring, long currentId) {
        Run r = local();
        for (Slot s : ring) {
            if (s.id != 0 && !s.queuedToDriver && !s.submitted && s.id < currentId && completedId >= s.id && sending != s.id) {
                if (recording == s) recording = null;
                if (recordingInit == s) recordingInit = null;
                if (r != null && s.generation == r.began) r.missing++;
                abandonedSlots++;
                s.clear();
            }
        }
    }

    public static void begin(VulkanDevice device, VkCommandBuffer cmd, long id, long semaphore) {
        if (!LIVE_DISPATCH.validCommandDevice(device, cmd)) return;
        beginInternal(device, cmd, cmd, id, semaphore, true);
    }

    static void beginInternal(Object deviceKey, VkCommandBuffer cmd, Object cmdRef, long id, long semaphore, boolean autoCreate) {
        if (owner != null && owner.deviceKey == deviceKey && id > 0) {
            owner.lastKnownSubmitId = Math.max(owner.lastKnownSubmitId, id);
            if (!owner.failed) owner.reclaimNeverSubmittedSlots(id);
        }
        Run r = local();
        if (r == null || r.draining || id <= 0 || cmdRef == null) return;
        if (owner != null && (owner.failed || owner.pool == 0)) { r.errors++; finish(); return; }
        try {
            if (owner == null) {
                if (!autoCreate || !(deviceKey instanceof VulkanDevice vd)) return;
                owner = new GpuCapture(vd);
                if (owner.pool == 0) { r.errors++; status = "Timestamp queries unavailable"; finish(); return; }
            }
            GpuCapture g = owner;
            g.lastKnownSubmitId = Math.max(g.lastKnownSubmitId, id);
            if (g.deviceKey != deviceKey || g.failed || g.pool == 0) { r.dropped++; return; }
            if (g.recording != null) {
                if (!g.recording.sealed && !g.recording.queuedToDriver && g.recording.id < id && g.completedId >= g.recording.id) {
                    if (g.recording.generation == r.began) r.missing++;
                    g.abandonedSlots++;
                    g.recording.clear();
                    g.recording = null;
                } else {
                    r.dropped++;
                    return;
                }
            }
            if (g.lastRun != r.began) {
                long vkAddr = g.vk != null ? g.vk.address() : 0L;
                r.event("device", r.frame, id, System.nanoTime(), -1, -1, vkAddr, g.queueAddress);
                r.event("clock", r.frame, id, System.nanoTime(), -1, -1, g.bits, Float.floatToRawIntBits(g.period));
                r.event("queue", r.frame, id, System.nanoTime(), -1, -1, g.family, semaphore);
                g.lastRun = r.began;
            }
            Slot s = g.allocateSlot(g.slots, false);
            if (s == null) { r.dropped++; return; }
            s.frame = r.frame;
            s.id = id;
            s.cmd = cmd;
            s.cmdRef = cmdRef;
            s.cmdAddr = g.dispatch.commandAddress(cmd);
            s.generation = r.began;
            s.began = System.nanoTime();
            g.dispatch.resetQueryPool(cmd, g.pool, s.first, WIDTH);
            g.recording = s;
            g.openMark(s, "commands");
        } catch (RuntimeException e) { fault(r); }
    }

    public static void beginInit(VulkanDevice device, VkCommandBuffer cmd, long id) {
        if (!INIT_ENABLED || !LIVE_DISPATCH.validCommandDevice(device, cmd)) return;
        beginInitInternal(device, cmd, cmd, id);
    }

    static void beginInitInternal(Object deviceKey, VkCommandBuffer cmd, Object cmdRef, long id) {
        Run r = local();
        GpuCapture g = owner;
        if (r == null || r.draining || g == null || !g.trackInit || g.initSlots == null
                || g.deviceKey != deviceKey || g.failed || g.pool == 0 || id <= 0 || cmdRef == null) return;
        try {
            if (g.recordingInit != null) { r.dropped++; return; }
            Slot s = g.allocateSlot(g.initSlots, true);
            if (s == null) { r.dropped++; return; }
            s.frame = r.frame;
            s.id = id;
            s.cmd = cmd;
            s.cmdRef = cmdRef;
            s.cmdAddr = g.dispatch.commandAddress(cmd);
            s.generation = r.began;
            s.began = System.nanoTime();
            g.dispatch.resetQueryPool(cmd, g.pool, s.first, INIT_WIDTH);
            s.cpu[0] = s.began;
            s.labels[0] = "init_commands";
            s.used = 1;
            s.depth = 1;
            g.dispatch.writeTimestamp(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, g.pool, s.first);
            g.recordingInit = s;
        } catch (RuntimeException e) { fault(r); }
    }

    public static void endInit(VulkanDevice device, VkCommandBuffer cmd) {
        if (!INIT_ENABLED) return;
        endInitInternal(device, cmd);
    }

    static void endInitInternal(Object deviceKey, Object cmdRef) {
        GpuCapture g = owner;
        if (g == null || g.deviceKey != deviceKey || g.failed || g.recordingInit == null) return;
        Slot s = g.recordingInit;
        g.recordingInit = null;
        if (cmdRef != s.cmdRef) { fault(local()); return; }
        try {
            s.cpu[1] = System.nanoTime();
            s.starts[1] = 0;
            s.labels[1] = null;
            g.dispatch.writeTimestamp(s.cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, g.pool, s.first + 1);
            s.used = 2;
            s.depth = 0;
            s.sealed = true;
        } catch (RuntimeException e) { fault(local()); }
    }

    private static void fault(Run r) {
        if (owner != null) owner.failed = true;
        if (r != null) { r.errors++; finish(); }
    }

    private long openMark(Slot s, String label) {
        int i = s.used;
        if (!hasRoom(i, s.depth)) {
            Run r = local();
            if (r != null) { r.dropped++; r.scopeNoRoom++; }
            return 0L;
        }
        long token = ++scopeSeq;
        if (token == 0L) token = ++scopeSeq;
        int d = s.depth++;
        s.stack[d] = i;
        s.tokens[d] = token;
        s.labels[i] = label;
        s.cpu[i] = System.nanoTime();
        dispatch.writeTimestamp(s.cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, pool, s.first + i);
        s.used++;
        return token;
    }

    private void closeMarkByToken(Slot s, String label, long token) {
        Run r = local();
        int matchDepth = -1;
        for (int d = s.depth - 1; d >= 1; d--) {
            if (s.tokens[d] == token) {
                matchDepth = d;
                break;
            }
        }
        if (matchDepth < 0) {
            if (r != null) { r.missing++; r.scopeBroken++; }
            return;
        }
        if (matchDepth < s.depth - 1) {
            int abandonedInner = (s.depth - 1) - matchDepth;
            if (r != null) { r.missing += abandonedInner; r.scopeUnclosed += abandonedInner; }
            s.depth = matchDepth + 1;
        }
        int startIdx = s.stack[matchDepth];
        if (!label.equals(s.labels[startIdx])) {
            if (r != null) { r.missing++; r.scopeUnmatched++; }
            return;
        }
        int i = s.used;
        s.depth = matchDepth;
        s.starts[i] = startIdx;
        s.labels[i] = null;
        s.cpu[i] = System.nanoTime();
        dispatch.writeTimestamp(s.cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, pool, s.first + i);
        s.used++;
    }

    private void closeTopMark(Slot s, String label) {
        int minDepth = "commands".equals(label) ? 0 : 1;
        Run r = local();
        if (s.depth <= minDepth || !label.equals(s.labels[s.stack[s.depth - 1]])) {
            if (r != null) { r.missing++; r.scopeUnmatched++; }
            return;
        }
        int i = s.used;
        s.starts[i] = s.stack[--s.depth];
        s.labels[i] = null;
        s.cpu[i] = System.nanoTime();
        dispatch.writeTimestamp(s.cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, pool, s.first + i);
        s.used++;
    }

    public static long openScope(String label) {
        GpuCapture g = owner;
        if (g == null || !g.detailEnabled || g.failed || !active()) return 0L;
        if (MODE.equals("cutout") && (label.equals("upload") || label.equals("composite"))) return 0L;
        Run r = local();
        if (r == null) return 0L;
        Slot s = g.recording;
        if (s == null || s.generation != r.began) {
            r.dropped++;
            r.scopeNoBuffer++;
            return 0L;
        }
        try {
            return g.openMark(s, label);
        } catch (RuntimeException e) {
            fault(r);
            return 0L;
        }
    }

    public static void closeScope(String label, long token) {
        GpuCapture g = owner;
        if (token == 0L || g == null || !g.detailEnabled || g.failed) return;
        Run r = local();
        Slot s = g.recording;
        if (s == null || (r != null && s.generation != r.began)) {
            if (r != null) { r.missing++; r.scopeBroken++; }
            return;
        }
        try {
            g.closeMarkByToken(s, label, token);
        } catch (RuntimeException e) {
            fault(r);
        }
    }

    public static void scope(String label, boolean open) {
        if (open) {
            openScope(label);
            return;
        }
        GpuCapture g = owner;
        if (g == null || !g.detailEnabled || g.failed || !active()) return;
        if (MODE.equals("cutout") && (label.equals("upload") || label.equals("composite"))) return;
        Run r = local();
        Slot s = g.recording;
        if (s == null || (r != null && s.generation != r.began)) return;
        try {
            g.closeTopMark(s, label);
        } catch (RuntimeException e) {
            fault(r);
        }
    }

    public static void end(VulkanDevice device, VkCommandBuffer cmd) {
        endInternal(device, cmd);
    }

    static void endInternal(Object deviceKey, Object cmdRef) {
        if (owner == null || owner.deviceKey != deviceKey || owner.failed || owner.recording == null) return;
        Slot s = owner.recording;
        owner.recording = null;
        if (cmdRef != s.cmdRef) { fault(local()); return; }
        try {
            if (s.depth != 1) {
                int unclosed = Math.max(1, s.depth - 1);
                Run r = local();
                if (r != null) { r.missing += unclosed; r.scopeUnclosed += unclosed; }
            }
            s.depth = 1;
            s.stack[0] = 0;
            owner.closeTopMark(s, "commands");
            s.sealed = true;
        } catch (RuntimeException e) { fault(local()); }
    }

    public static void observe(String name, long id, long start, long x, long y) {
        Run r = local();
        if (r != null && !r.draining) {
            if (id == 0 && owner != null && owner.recording != null) id = owner.recording.id;
            r.event(name, r.frame, id, start, System.nanoTime() - start, -1, x, y);
        }
    }

    public static void beforeSubmit(VulkanDevice d, long id) {
        beforeSubmitInternal(d, id);
    }

    static void beforeSubmitInternal(Object deviceKey, long id) {
        GpuCapture g = owner;
        if (g == null || g.deviceKey != deviceKey) return;
        g.sending = id;
        g.nativeSubmitEntered = false;
        g.lastKnownSubmitId = Math.max(g.lastKnownSubmitId, id);
        Run r = local();
        if (r != null && !r.draining && r.copyCount > 0) {
            observe("migration", id, System.nanoTime(), r.copyBytes, r.copyCount);
            r.copyBytes = r.copyCount = 0;
        }
    }

    public static void enteringSubmit(VkQueue queue) {
        enteringSubmitInternal(queue != null ? queue.address() : 0L);
    }

    static void enteringSubmitInternal(long queueAddr) {
        GpuCapture g = owner;
        if (g == null || g.queueAddress != queueAddr) return;
        if (g.sending != 0) {
            g.nativeSubmitEntered = true;
            long id = g.sending;
            for (Slot s : g.slots) if (s.sealed && s.id == id) s.queuedToDriver = true;
            if (g.initSlots != null) for (Slot s : g.initSlots) if (s.sealed && s.id == id) s.queuedToDriver = true;
        } else if (g.closing) {
            // Encoder.destroy() closes submissionBuilder directly without beforeSubmit().
            for (Slot s : g.slots) if (s.sealed && !s.submitted) s.queuedToDriver = true;
            if (g.initSlots != null) for (Slot s : g.initSlots) if (s.sealed && !s.submitted) s.queuedToDriver = true;
        }
    }

    public static void submitAborted(VkQueue queue) {
        submitAbortedInternal(queue != null ? queue.address() : 0L);
    }

    static void submitAbortedInternal(long queueAddr) {
        GpuCapture g = owner;
        if (g == null || g.queueAddress != queueAddr) return;
        if (g.nativeSubmitEntered || g.closing) {
            g.sending = 0;
            g.nativeSubmitEntered = false;
            fault(local());
        }
    }

    public static void submitted(VkQueue queue, int result, long started) {
        submittedInternal(queue != null ? queue.address() : 0L, result, started);
    }

    static void submittedInternal(long queueAddr, int result, long started) {
        GpuCapture g = owner;
        if (g == null || g.queueAddress != queueAddr) return;
        if (result == VK_ERROR_DEVICE_LOST) g.deviceLost = true;
        if (g.sending == 0) {
            if (g.closing && result != VK_SUCCESS) fault(local());
            return;
        }
        long id = g.sending;
        g.sending = 0;
        g.nativeSubmitEntered = false;
        Run r = local();
        if (g.syncEnabled && r != null && !r.draining) observe("nativeSubmit", id, started, result, queueAddr);
        if (result != VK_SUCCESS) { fault(r); return; }
        for (Slot s : g.slots) s.accept(id, result);
        if (g.initSlots != null) for (Slot s : g.initSlots) s.accept(id, result);
    }

    public static void waiting(VulkanDevice device, long id) {
        if (SYNC && owner != null && owner.deviceKey == device && active()) owner.waitId = id;
    }

    public static void waited(VulkanDevice device, long start, int result) {
        waitedInternal(device, start, result);
    }

    static void waitedInternal(Object deviceKey, long start, int result) {
        GpuCapture g = owner;
        if (g == null || g.deviceKey != deviceKey) return;
        if (result == VK_ERROR_DEVICE_LOST) {
            g.deviceLost = true;
            fault(local());
            return;
        }
        if (g.syncEnabled && active()) {
            observe("nativeWait", g.waitId, start, result, 0);
            g.waitId = 0;
        }
    }

    public static void closing(VulkanDevice device) {
        closingInternal(device);
    }

    static void closingInternal(Object deviceKey) {
        if (owner != null && owner.deviceKey == deviceKey) owner.closing = true;
    }

    public static void idle(VkQueue queue, int rc) {
        idleInternal(queue != null ? queue.address() : 0L, rc);
    }

    static void idleInternal(long queueAddr, int rc) {
        if (owner != null && owner.closing && owner.queueAddress == queueAddr) {
            if (rc == VK_ERROR_DEVICE_LOST) owner.deviceLost = true;
            owner.idle = (rc == VK_SUCCESS || rc == VK_ERROR_DEVICE_LOST);
            if (rc != VK_SUCCESS) owner.failed = true;
        }
    }

    public static void retire(VulkanDevice device, long completed) {
        retireInternal(device, completed);
    }

    static void retireInternal(Object deviceKey, long completed) {
        GpuCapture g = owner;
        if (g == null || g.deviceKey != deviceKey) return;
        g.completedId = Math.max(g.completedId, completed);
        if (g.failed || g.deviceLost) return;
        Run r = local();
        try {
            if (g.initSlots != null) {
                for (Slot s : g.initSlots) {
                    if (!g.failed && s.ready(completed)) {
                        if (r == null || s.generation != r.began) s.clear();
                        else g.readInit(s, r);
                    }
                }
            }
            for (Slot s : g.slots) {
                if (!g.failed && s.ready(completed)) {
                    if (r == null || s.generation != r.began) s.clear();
                    else g.read(s, r);
                }
            }
            g.reclaimNeverSubmittedSlots(g.lastKnownSubmitId);
        } catch (RuntimeException e) {
            fault(local());
        }
        Run current = local();
        if (current != null && current.draining) completeDrain(current);
    }

    private void readInit(Slot s, Run r) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer values = stack.callocLong(4);
            int rc = dispatch.getQueryPoolResults(vk, pool, s.first, 2, values);
            if (rc == VK_ERROR_DEVICE_LOST) deviceLost = true;
            if (rc != VK_SUCCESS && rc != VK_NOT_READY) { fault(r); return; }
            for (int i = 0; i < 2; i++) {
                if (rc != VK_SUCCESS || values.get(i * 2 + 1) == 0) {
                    r.late++;
                    if (!retry(s)) { r.missing++; s.clear(); }
                    return;
                }
                s.ticks[i] = values.get(i * 2);
            }
            long now = System.nanoTime();
            if (syncEnabled) r.event("init_ticks", s.frame, s.id, s.began, -1, -1, s.ticks[0], s.ticks[1]);
            long ns = elapsed(s.ticks[0], s.ticks[1], bits, period, now - s.began);
            if (ns < 0) r.missing++;
            r.event("init_commands", s.frame, s.id, s.cpu[0], s.cpu[1] - s.cpu[0], ns, s.cmdAddr, now);
            s.clear();
        }
    }

    private void read(Slot s, Run r) {
        if (s.generation != r.began) { s.clear(); return; }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer values = stack.callocLong(s.used * 2);
            int rc = dispatch.getQueryPoolResults(vk, pool, s.first, s.used, values);
            if (rc == VK_ERROR_DEVICE_LOST) deviceLost = true;
            if (rc != VK_SUCCESS && rc != VK_NOT_READY) { fault(r); return; }
            for (int i = 0; i < s.used; i++) {
                if (rc != VK_SUCCESS || values.get(i * 2 + 1) == 0) {
                    r.late++;
                    if (!retry(s)) { r.missing++; s.clear(); }
                    return;
                }
                s.ticks[i] = values.get(i * 2);
            }
            long now = System.nanoTime();
            if (syncEnabled) r.event("ticks", s.frame, s.id, s.began, -1, -1, s.ticks[0], s.ticks[s.used - 1]);
            for (int i = 1; i < s.used; i++) if (s.labels[i] == null) {
                int j = s.starts[i];
                long ns = elapsed(s.ticks[j], s.ticks[i], bits, period, now - s.began);
                if (ns < 0) r.missing++;
                String label = s.labels[j];
                for (int k = i + 1; k < s.used; k++) {
                    if (s.labels[k] == null && s.starts[k] < j && "shadow".equals(s.labels[s.starts[k]])) {
                        label = "shadow_" + label;
                        break;
                    }
                }
                r.event(label, s.frame, s.id, s.cpu[j], s.cpu[i] - s.cpu[j], ns, s.cmdAddr, now);
            }
            s.clear();
        }
    }

    boolean hasSubmittedInFlight() {
        for (Slot s : slots) if (s.inFlight(completedId)) return true;
        if (initSlots != null) for (Slot s : initSlots) if (s.inFlight(completedId)) return true;
        return false;
    }

    // Encoder.destroy drains its graphics queue; wrapped with try/finally in GpuEncoderMixin.
    public static void destroy(VulkanDevice device) {
        destroyInternal(device);
    }

    static void destroyInternal(Object deviceKey) {
        if (owner == null || deviceKey != owner.deviceKey) return;
        GpuCapture g = owner;
        if (local() != null) {
            if (g.idle && !g.failed && !g.deviceLost) retireInternal(deviceKey, Long.MAX_VALUE);
            finish();
        }
        boolean canDestroyPool = g.idle || g.deviceLost || !g.hasSubmittedInFlight();
        if (g.pool != 0) {
            if (canDestroyPool) {
                g.dispatch.destroyQueryPool(g.vk, g.pool);
                g.pool = 0;
                g.destroyedPools++;
            } else {
                g.failed = true;
                g.unreleasedPools++;
            }
        }
        lastDestroyedOwner = g;
        owner = null;
    }

    // Package-private test hooks for lifecycle & fake dispatch verification.
    static void installTestOwner(GpuCapture testOwner, Run testRun) {
        owner = testOwner;
        run = testRun;
        lastDestroyedOwner = null;
        bytes = 0;
    }

    static void resetTestState() {
        owner = null;
        run = null;
        lastDestroyedOwner = null;
        bytes = 0;
        testExportOverride = null;
        synchronized (EXPORT_LOCK) {
            EXPORT_QUEUE.clear();
            rejectedExports = 0;
            completedExports = 0;
        }
    }

    static GpuCapture currentOwnerForTest() { return owner; }
    static GpuCapture lastDestroyedOwnerForTest() { return lastDestroyedOwner; }
    static Run currentRunForTest() { return run; }
}
