package dev.sodiumintel;

import java.util.ArrayDeque;
import java.util.List;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Byte-bounded pacing and safe off-thread destruction policy for already-GPU-idle
 * {@code VulkanGpuBuffer.Direct} buffers retired through {@code DestructionQueue.rotate()} on
 * Intel Windows WDDM drivers.
 *
 * <p>On Intel Windows WDDM, synchronous {@code vkFreeMemory} calls inside {@code vmaDestroyBuffer}
 * can stall the render thread for 95–250+ ms per 256–780 MiB allocation. RenderPearl creates its
 * {@code VmaAllocator} with internal synchronization enabled (no
 * {@code VMA_ALLOCATOR_CREATE_EXTERNALLY_SYNCHRONIZED_BIT}), and buffers only reach
 * {@code DestructionQueue.rotate()} after the GPU has finished executing the owning submit.
 * A single daemon worker uses a soft backpressure threshold and drains before device teardown.
 * The effect on stalls and retained physical memory requires measurement.
 */
public final class DestructionPacingPolicy {
    public static final long MIN_PACED_BUFFER_BYTES = 1L * 1024L * 1024L;
    public static final long MAX_FRAME_DESTROY_BYTES = 32L * 1024L * 1024L;
    public static final int MAX_FRAME_DESTROY_COUNT = 2;
    public static final long HARD_PENDING_BYTES_UMA = 256L * 1024L * 1024L;
    public static final long HARD_PENDING_BYTES_DISCRETE = 512L * 1024L * 1024L;

    private DestructionPacingPolicy() {
    }

    public static boolean shouldPaceBuffer(long bufferBytes) {
        return bufferBytes >= MIN_PACED_BUFFER_BYTES;
    }

    /** Historical method retained for compatibility; the result is a soft threshold. */
    public static long hardPendingBytesCap(IntelHardware.Profile profile) {
        return softPendingBytesThreshold(profile);
    }

    public static long softPendingBytesThreshold(IntelHardware.Profile profile) {
        if (profile == null || !profile.isWindowsWddm()) {
            return 0L;
        }
        return profile.isDiscreteArc() ? HARD_PENDING_BYTES_DISCRETE : HARD_PENDING_BYTES_UMA;
    }

    /**
     * FIFO deferred queue for already GPU-idle buffers with per-frame pacing and hard byte ceiling.
     */
    public static final class PacedBufferQueue<T> {
        private final ArrayDeque<Entry<T>> pending = new ArrayDeque<>();
        private long pendingBytes;

        public void enqueue(T item, long bytes) {
            long safeBytes = Math.max(0L, bytes);
            if (safeBytes > Long.MAX_VALUE - pendingBytes)
                throw new IllegalArgumentException("pending byte overflow");
            pending.addLast(new Entry<>(item, safeBytes));
            pendingBytes += safeBytes;
        }

        /**
         * Destroys up to the per-frame soft budget (always at least 1 item when non-empty for forward
         * progress), then immediately drains any oldest excess required to keep
         * {@code pendingBytes <= hardCapBytes}.
         */
        public int drainForFrame(long frameByteBudget, int maxFrameCount, long hardCapBytes, Consumer<T> destroyer) {
            if (pending.isEmpty()) return 0;

            long effectiveHardCap = Math.max(0L, hardCapBytes);
            int effectiveMaxCount = Math.max(1, maxFrameCount);
            int destroyedCount = 0;
            long destroyedBytes = 0L;

            while (!pending.isEmpty()) {
                Entry<T> next = pending.peekFirst();
                if (destroyedCount >= 1 && (destroyedCount >= effectiveMaxCount
                        || destroyedBytes > frameByteBudget || next.bytes() > frameByteBudget - destroyedBytes)) {
                    break;
                }
                popAndDestroy(destroyer);
                destroyedCount++;
                destroyedBytes += next.bytes();
            }

            while (pendingBytes > effectiveHardCap && !pending.isEmpty()) {
                popAndDestroy(destroyer);
                destroyedCount++;
            }

            return destroyedCount;
        }

        /** Drains every pending buffer immediately (used on device close, world unload, or disable). */
        public int drainAll(Consumer<T> destroyer) {
            int destroyedCount = 0;
            while (!pending.isEmpty()) {
                popAndDestroy(destroyer);
                destroyedCount++;
            }
            pendingBytes = 0L;
            return destroyedCount;
        }

        private void popAndDestroy(Consumer<T> destroyer) {
            Entry<T> entry = pending.removeFirst();
            pendingBytes = Math.max(0L, pendingBytes - entry.bytes());
            destroyer.accept(entry.item());
        }

        public long pendingBytes() {
            return pendingBytes;
        }

        public int pendingCount() {
            return pending.size();
        }

        public boolean isEmpty() {
            return pending.isEmpty();
        }
    }

    /**
     * Owns accepted, GPU-idle buffers until each destroy callback finishes. The byte limit is a
     * soft backpressure threshold, not a strict maximum: one whole incoming batch may exceed it.
     * The worker and callbacks never execute while holding the queue monitor.
     */
    public static final class AsyncBufferDestroyer<T> implements AutoCloseable {
        private final Object lock = new Object();
        private final ArrayDeque<Entry<T>> queue = new ArrayDeque<>();
        private final IdentityHashMap<T, Boolean> owned = new IdentityHashMap<>();
        private final Consumer<T> destroyer;
        private final Consumer<Throwable> errorHandler;
        private final String threadName;
        private long queuedBytes, inFlightBytes, peakBytes, maxOvershootBytes;
        private long acceptedItems, completedItems, failureCount, waitCount, waitNanos, maxWaitNanos, overshootAdmissions;
        private int inFlightCount, peakCount;
        private volatile Thread worker;
        private boolean closed, failed, workerStopped;

        public AsyncBufferDestroyer(Consumer<T> destroyer, Consumer<Throwable> errorHandler, String threadName) {
            this.destroyer = Objects.requireNonNull(destroyer, "destroyer");
            this.errorHandler = errorHandler;
            this.threadName = threadName == null || threadName.isBlank() ? "sodium-intel-wddm-destroy" : threadName;
        }

        /**
         * Validate the whole batch before transfer. Rejection leaves it entirely with the caller.
         * If previous queued + executing logical bytes exceed the soft threshold, the caller waits;
         * interruption stops admission and preserves its interrupted status. No maximum batch size.
         */
        /** Identities already admitted or reserved by another submitter. Never destroy from this caller. */
        public static final class AlreadyOwnedException extends IllegalArgumentException {
            private final List<?> identities;
            private AlreadyOwnedException(List<?> identities) {
                super("resource already owned");
                this.identities = List.copyOf(identities);
            }
            public List<?> identities() { return identities; }
        }
        private void checkNotOwned(List<Entry<T>> batch) {
            List<T> duplicates = null;
            for (Entry<T> entry : batch) if (owned.containsKey(entry.item())) {
                if (duplicates == null) duplicates = new ArrayList<>();
                duplicates.add(entry.item());
            }
            if (duplicates != null) throw new AlreadyOwnedException(duplicates);
        }

        public boolean submitBatch(List<T> items, long[] sizes, long softThresholdBytes) {
            Objects.requireNonNull(items, "items");
            if (sizes == null || sizes.length != items.size() || softThresholdBytes < 0)
                throw new IllegalArgumentException("sizes must match items and threshold must be nonnegative");
            if (items.isEmpty()) return true;
            var batch = new ArrayList<Entry<T>>(items.size());
            var unique = new IdentityHashMap<T, Boolean>();
            long incoming = 0;
            for (int i = 0; i < sizes.length; i++) {
                T item = Objects.requireNonNull(items.get(i), "item");
                if (sizes[i] < 0 || unique.put(item, Boolean.TRUE) != null)
                    throw new IllegalArgumentException("negative size or duplicate identity");
                try { incoming = Math.addExact(incoming, sizes[i]); }
                catch (ArithmeticException e) { throw new IllegalArgumentException("batch byte overflow", e); }
                batch.add(new Entry<>(item, sizes[i]));
            }
            synchronized (lock) {
                checkNotOwned(batch);
                if (closed || failed) return false;
                // Reserve identities before releasing the monitor. Otherwise another producer can
                // submit and finish destroying a shared item while this one is still asleep.
                boolean waiting = pendingBytesLocked() > softThresholdBytes;
                if (waiting) {
                    if (Thread.currentThread() == worker) return false;
                    for (Entry<T> entry : batch) owned.put(entry.item(), Boolean.TRUE);
                    try {
                        if (!awaitCapacity(softThresholdBytes)) return false;
                    } finally {
                        // The lock remains held through the actual transfer.
                        for (Entry<T> entry : batch) owned.remove(entry.item());
                    }
                }
                long newTotal;
                try { newTotal = Math.addExact(pendingBytesLocked(), incoming); }
                catch (ArithmeticException e) { throw new IllegalArgumentException("pending byte overflow", e); }
                ensureWorkerStartedLocked();
                for (Entry<T> entry : batch) {
                    queue.addLast(entry);
                    owned.put(entry.item(), Boolean.TRUE);
                }
                queuedBytes += incoming;
                acceptedItems = saturatedAdd(acceptedItems, batch.size());
                peakBytes = Math.max(peakBytes, newTotal);
                peakCount = Math.max(peakCount, queue.size() + inFlightCount);
                long excess = Math.max(0, newTotal - softThresholdBytes);
                maxOvershootBytes = Math.max(maxOvershootBytes, excess);
                if (excess > 0) overshootAdmissions = saturatedAdd(overshootAdmissions, 1);
                lock.notifyAll();
                return true;
            }
        }

        // Called with the monitor held. There is no time bound on a native destruction fallback.
        private boolean awaitCapacity(long softThresholdBytes) {
                while (!closed && !failed && pendingBytesLocked() > softThresholdBytes) {
                    long start = System.nanoTime();
                    waitCount++;
                    try { lock.wait(); }
                    catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return false;
                    } finally {
                        long elapsed = Math.max(0L, System.nanoTime() - start);
                        waitNanos = saturatedAdd(waitNanos, elapsed);
                        maxWaitNanos = Math.max(maxWaitNanos, elapsed);
                    }
                }
                return !closed && !failed;
        }

        public void drainAndWait() {
            if (Thread.currentThread() == worker) throw new IllegalStateException("worker cannot drain itself");
            boolean interrupted = false;
            try {
                synchronized (lock) {
                    while (!queue.isEmpty() || inFlightCount != 0) {
                        if (workerStopped) throw new IllegalStateException("destroy worker stopped with pending work");
                        try { lock.wait(); } catch (InterruptedException e) { interrupted = true; }
                    }
                }
            } finally { if (interrupted) Thread.currentThread().interrupt(); }
        }

        @Override public void close() {
            if (Thread.currentThread() == worker) throw new IllegalStateException("worker cannot close itself");
            boolean interrupted = false;
            Thread toJoin;
            synchronized (lock) { closed = true; toJoin = worker; lock.notifyAll(); }
            if (toJoin != null) {
                while (toJoin.isAlive()) {
                    try { toJoin.join(); } catch (InterruptedException e) { interrupted = true; }
                }
            }
            if (interrupted) Thread.currentThread().interrupt();
            synchronized (lock) {
                if (!queue.isEmpty() || inFlightCount != 0)
                    throw new IllegalStateException("destroy worker stopped with pending work");
            }
        }

        // Wait for the close transition, without waiting for callbacks to finish.
        void awaitCloseStarted() throws InterruptedException {
            synchronized (lock) { while (!closed) lock.wait(); }
        }
        public long pendingBytes() { synchronized (lock) { return pendingBytesLocked(); } }
        public int pendingCount() { synchronized (lock) { return queue.size() + inFlightCount; } }
        public boolean isEmpty() { synchronized (lock) { return queue.isEmpty() && inFlightCount == 0; } }
        private long pendingBytesLocked() { return queuedBytes + inFlightBytes; }

        public Snapshot snapshot() {
            synchronized (lock) {
                return new Snapshot(queuedBytes, queue.size(), inFlightBytes, inFlightCount, peakBytes,
                        peakCount, maxOvershootBytes, acceptedItems, completedItems, failureCount,
                        waitCount, waitNanos, maxWaitNanos, overshootAdmissions, failed, closed);
            }
        }
        public record Snapshot(long queuedBytes, int queuedCount, long inFlightBytes, int inFlightCount,
                               long peakBytes, int peakCount, long maxOvershootBytes, long acceptedItems,
                               long completedItems, long failures, long waitCount, long waitNanos,
                               long maxWaitNanos, long overshootAdmissions, boolean failed, boolean closed) { }

        private static long saturatedAdd(long a, long b) {
            return b > Long.MAX_VALUE - a ? Long.MAX_VALUE : a + b;
        }
        private void ensureWorkerStartedLocked() {
            if (worker != null) return;
            Thread thread = new Thread(this::runWorker, threadName);
            thread.setDaemon(true);
            thread.start();
            worker = thread;
        }
        private void runWorker() {
            boolean interrupted = false;
            try {
                while (true) {
                    Entry<T> entry;
                    synchronized (lock) {
                        while (queue.isEmpty() && !closed) {
                            try { lock.wait(); } catch (InterruptedException e) { interrupted = true; }
                        }
                        if (queue.isEmpty() && closed) return;
                        entry = queue.removeFirst();
                        queuedBytes -= entry.bytes();
                        inFlightBytes += entry.bytes();
                        inFlightCount++;
                    }
                    try {
                        destroyer.accept(entry.item());
                    } catch (Throwable error) {
                        synchronized (lock) { failed = true; failureCount = saturatedAdd(failureCount, 1); lock.notifyAll(); }
                        if (errorHandler != null) {
                            try { errorHandler.accept(error); }
                            catch (Throwable ignored) { synchronized (lock) { failureCount = saturatedAdd(failureCount, 1); } }
                        }
                    } finally {
                        synchronized (lock) {
                            inFlightBytes -= entry.bytes();
                            inFlightCount--;
                            owned.remove(entry.item());
                            completedItems = saturatedAdd(completedItems, 1);
                            lock.notifyAll();
                        }
                    }
                }
            } finally {
                synchronized (lock) {
                    workerStopped = true;
                    if (!queue.isEmpty() || inFlightCount != 0) failed = true;
                    lock.notifyAll();
                }
                if (interrupted) Thread.currentThread().interrupt();
            }
        }
    }

    private record Entry<T>(T item, long bytes) {
    }
}
