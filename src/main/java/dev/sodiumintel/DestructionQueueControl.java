package dev.sodiumintel;

/** Bridge implemented by {@code DestructionQueueMixin} for world unload and shutdown drains. */
public interface DestructionQueueControl {
    void sodiumIntel$drainOnUnload();

    boolean sodiumIntel$drainPendingAsync();

    long sodiumIntel$pendingDeferredBytes();

    DestructionPacingPolicy.AsyncBufferDestroyer.Snapshot sodiumIntel$snapshot();
}
