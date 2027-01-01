package dev.sodiumintel.runtime;

import dev.javaruntime.api.RuntimeCompanionSpi;
import dev.javaruntime.api.RuntimePressureSnapshot;

/** Only the provider resolves this custom Fabric entrypoint. Never referenced by the client initializer. */
public final class RuntimePressureBridge implements RuntimeCompanionSpi, FrameBudget.Source {
    private final FrameBudget budget;
    private RuntimePressureSnapshot snapshot;
    private long gcEnd;
    private boolean hasGc;

    public RuntimePressureBridge() {
        this(FrameBudget.CLIENT);
    }

    RuntimePressureBridge(FrameBudget budget) {
        this.budget = budget;
    }

    @Override
    public void onRuntimeReady(RuntimePressureSnapshot pressure) {
        snapshot = pressure;
        budget.attach(this);
    }

    @Override
    public int sample(long nowNs) {
        RuntimePressureSnapshot view = snapshot;
        int state = view.hitchBudgetState();
        // One bounded seqlock attempt. Keep the preceding end time if the writer intervenes.
        long sequence = view.gcSequence();
        if (sequence != 0 && (sequence & 1L) == 0) {
            long timestamp = view.lastGcTimestampNs();
            if (view.isGcStable(sequence)) {
                gcEnd = timestamp;
                hasGc = true;
            }
        }
        long age = nowNs - gcEnd;
        int flags = switch (state) {
            case RuntimePressureSnapshot.ELEVATED -> FrameBudget.ELEVATED;
            case RuntimePressureSnapshot.CRITICAL -> FrameBudget.CRITICAL;
            default -> 0;
        };
        if (hasGc && age >= 0 && age < 16_000_000L) flags |= FrameBudget.RECENT_GC;
        return flags;
    }
}
