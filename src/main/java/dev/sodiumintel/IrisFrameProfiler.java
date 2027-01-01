package dev.sodiumintel;

/**
 * One owner (the client thread) rotates windows. Only a Window escapes to worker threads.
 * It never retains Minecraft or the session, and its identity is never reused, even across captures.
 */
public final class IrisFrameProfiler {
    static final String CSV_SUFFIX =
            ",iris_binding_calls,iris_binding_elapsed_ns,iris_clear_calls,iris_clear_elapsed_ns";

    public enum Kind { BIND, CLEAR }

    private volatile Window current = new Window();
    private int frames;
    private long bindCalls, clearCalls, bindElapsed, clearElapsed;
    private long bindEntries, clearEntries, discardedFrames, unfinished, failures;

    public Window current() {
        return current;
    }

    // The owner calls this once per boundary, including the initial partial and ineligible frames.
    Window rotate(boolean record) {
        return seal(record, new Window());
    }

    void close() {
        seal(false, null);
    }

    private Window seal(boolean record, Window next) {
        Window old = current;
        if (old == null) throw new IllegalStateException("Capture already closed");
        synchronized (old) {
            old.closed = true;
            current = next;
        }
        bindEntries += old.bindEntries;
        clearEntries += old.clearEntries;
        failures += old.failed;
        unfinished += old.bindEntries + old.clearEntries - old.bindCalls - old.clearCalls - old.failed;
        if (!record) {
            if (next != null) discardedFrames++;
            return null;
        }
        frames++;
        bindCalls += old.bindCalls;
        clearCalls += old.clearCalls;
        bindElapsed += old.bindElapsed;
        clearElapsed += old.clearElapsed;
        return old;
    }

    String report() {
        return "captured_frames=" + frames + " discarded_frames=" + discardedFrames
                + " iris_binding_calls=" + bindCalls + " iris_binding_elapsed_ns=" + bindElapsed
                + " iris_clear_calls=" + clearCalls + " iris_clear_elapsed_ns=" + clearElapsed
                + " all_bind_entries=" + bindEntries + " all_clear_entries=" + clearEntries
                + " all_incomplete_at_boundary=" + unfinished + " all_failed=" + failures;
    }

    // Timers live exclusively on each invocation's stack. Locks protect accounting, never the Iris call.
    public static final class Window {
        private boolean closed;
        private long bindEntries, clearEntries, failed;
        private long bindCalls, clearCalls, bindElapsed, clearElapsed;

        private Window() {}

        public synchronized boolean enter(Kind kind) {
            if (closed) return false;
            if (kind == Kind.BIND) bindEntries++;
            else clearEntries++;
            return true;
        }

        public synchronized void exit(Kind kind, long nanos, boolean success) {
            if (closed) return;
            if (!success || nanos < 0) {
                failed++;
            } else if (kind == Kind.BIND) {
                bindCalls++;
                bindElapsed += nanos;
            } else {
                clearCalls++;
                clearElapsed += nanos;
            }
        }

        String csvSuffix() {
            return "," + bindCalls + "," + bindElapsed + "," + clearCalls + "," + clearElapsed;
        }
    }
}
