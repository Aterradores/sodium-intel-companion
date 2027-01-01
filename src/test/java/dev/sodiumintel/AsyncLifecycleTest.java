package dev.sodiumintel;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.jupiter.api.Assertions.*;

class AsyncLifecycleTest {
    @Test @Timeout(15)
    void blockedSubmitterReservesIdentityAndInterruptReleasesIt() throws Exception {
        Object first = new Object(), candidate = new Object();
        var entered = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var seen = Collections.synchronizedList(new ArrayList<Object>());
        var worker = new DestructionPacingPolicy.AsyncBufferDestroyer<Object>(item -> {
            entered.countDown();
            await(resume);
            seen.add(item);
        }, null, "reservation");
        var waiting = new FutureTask<>(() -> worker.submitBatch(List.of(candidate), new long[]{1}, 1));
        var producer = new Thread(waiting);
        try {
            assertTrue(worker.submitBatch(List.of(first), new long[]{2}, 1));
            await(entered);
            producer.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (worker.snapshot().waitCount() == 0 && System.nanoTime() - deadline < 0)
                Thread.sleep(1);
            assertTrue(worker.snapshot().waitCount() > 0);
            assertThrows(DestructionPacingPolicy.AsyncBufferDestroyer.AlreadyOwnedException.class,
                    () -> worker.submitBatch(List.of(candidate), new long[]{1}, 10));
            assertEquals(1, worker.pendingCount());
            producer.interrupt();
            assertFalse(waiting.get(5, TimeUnit.SECONDS));
            assertTrue(worker.submitBatch(List.of(candidate), new long[]{1}, 10));
        } finally {
            resume.countDown();
            worker.close();
            producer.join(1000);
        }
        assertEquals(List.of(first, candidate), seen);
    }

    private static void await(CountDownLatch latch) {
        try { if (!latch.await(10, TimeUnit.SECONDS)) throw new AssertionError("latch timeout"); }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
    }
    @Test void oversizedBatchHasExplicitSoftOvershootAndDrains() {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var seen = Collections.synchronizedList(new ArrayList<Object>());
        Object a = new Object(), b = new Object();
        var worker = new DestructionPacingPolicy.AsyncBufferDestroyer<Object>(x -> {
            entered.countDown(); await(release); seen.add(x);
        }, null, "slow-test");
        try {
            assertTrue(worker.submitBatch(List.of(a,b), new long[]{300,200}, 256));
            await(entered);
            var snap = worker.snapshot();
            assertEquals(500, snap.queuedBytes() + snap.inFlightBytes());
            assertEquals(2, snap.queuedCount() + snap.inFlightCount());
            assertEquals(500, snap.peakBytes()); assertEquals(244, snap.maxOvershootBytes());
            assertEquals(1, snap.overshootAdmissions());
            assertThrows(IllegalArgumentException.class, () -> worker.submitBatch(List.of(a),new long[]{1}, 256));
        } finally { release.countDown(); worker.close(); }
        assertEquals(List.of(a,b), seen); assertEquals(0,worker.pendingBytes());
        assertEquals(2, worker.snapshot().completedItems());
    }
    @Test void invalidBatchesAreNeverTransferred() {
        var calls = new AtomicInteger();
        try (var w = new DestructionPacingPolicy.AsyncBufferDestroyer<Object>(x -> calls.incrementAndGet(), null, "invalid")) {
            Object a = new Object();
            assertThrows(IllegalArgumentException.class, () -> w.submitBatch(List.of(a,a),new long[]{1,1},1));
            assertThrows(IllegalArgumentException.class, () -> w.submitBatch(List.of(a),new long[]{-1},1));
            assertThrows(IllegalArgumentException.class, () -> w.submitBatch(List.of(a),new long[]{},1));
            assertThrows(IllegalArgumentException.class, () -> w.submitBatch(List.of(a,new Object()),new long[]{Long.MAX_VALUE,1},1));
            assertThrows(NullPointerException.class, () -> w.submitBatch(Arrays.asList(a,null),new long[]{1,1},1));
            assertEquals(0,w.pendingCount()); assertEquals(0,calls.get());
        }
    }
    @Test void failureIsNotRetriedAndHandlerFailureDoesNotStrandAcceptedWork() {
        Object bad=new Object(), good=new Object(); var seen=Collections.synchronizedList(new ArrayList<>());
        var w=new DestructionPacingPolicy.AsyncBufferDestroyer<Object>(x -> {seen.add(x); if(x==bad) throw new IllegalStateException();},
            x -> {throw new IllegalStateException();}, "fail");
        assertTrue(w.submitBatch(List.of(bad,good),new long[]{10,20}, 100));
        w.drainAndWait();
        assertEquals(List.of(bad,good),seen); assertEquals(0,w.pendingBytes());
        assertEquals(2,w.snapshot().failures());
        assertFalse(w.submitBatch(List.of(new Object()),new long[]{1},100));
        w.close();
    }
    @Test void interruptedBackpressureRejectsWholeBatchAndPreservesInterrupt() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1); var started = new CountDownLatch(1);
        Object first=new Object(), second=new Object(); var seen=Collections.synchronizedList(new ArrayList<>());
        var w=new DestructionPacingPolicy.AsyncBufferDestroyer<Object>(x->{entered.countDown();await(release);seen.add(x);},null,"interrupt");
        try {
            assertTrue(w.submitBatch(List.of(first),new long[]{2},1)); await(entered);
            var result=new AtomicBoolean(true); var preserved=new AtomicBoolean();
            Thread submitter=new Thread(()->{started.countDown();result.set(w.submitBatch(List.of(second),new long[]{1},1)); preserved.set(Thread.currentThread().isInterrupted());});
            submitter.start(); await(started); submitter.interrupt(); submitter.join(10000);
            assertFalse(submitter.isAlive()); assertFalse(result.get()); assertTrue(preserved.get());
            assertEquals(1,w.pendingCount());
            assertTrue(w.snapshot().waitCount() >= 1);
            assertTrue(w.snapshot().waitNanos() >= w.snapshot().maxWaitNanos());
        } finally {release.countDown();w.close();}
        assertEquals(List.of(first),seen); assertFalse(w.submitBatch(List.of(second),new long[]{1},1));
    }
    @Test void closeWaitsForNativeCallbackAndPreservesInterruption() throws Exception {
        var entered=new CountDownLatch(1); var release=new CountDownLatch(1); var started=new CountDownLatch(1);
        var w=new DestructionPacingPolicy.AsyncBufferDestroyer<Object>(x->{entered.countDown();await(release);},null,"close");
        assertTrue(w.submitBatch(List.of(new Object()),new long[]{5},10)); await(entered);
        var restored=new AtomicBoolean();
        Thread closer=new Thread(()->{started.countDown();w.close();restored.set(Thread.currentThread().isInterrupted());});
        closer.start(); await(started); closer.interrupt(); release.countDown(); closer.join(10000);
        assertFalse(closer.isAlive()); assertTrue(restored.get()); assertEquals(0,w.pendingCount());
        assertTrue(w.snapshot().closed());
    }
    @Test @org.junit.jupiter.api.Timeout(15)
    void concurrentCloseRejectsSubmissionWithoutTakingOwnership() throws Exception {
        var entered=new CountDownLatch(1); var release=new CountDownLatch(1);
        Object first=new Object(), rejected=new Object();
        var seen=Collections.synchronizedList(new ArrayList<>());
        var w=new DestructionPacingPolicy.AsyncBufferDestroyer<Object>(x->{entered.countDown();await(release);seen.add(x);},null,"close-race");
        assertTrue(w.submitBatch(List.of(first),new long[]{5},10)); await(entered);
        Thread closer=new Thread(w::close); closer.start();
        try {
            w.awaitCloseStarted();
            assertFalse(w.submitBatch(List.of(rejected),new long[]{1},10));
            assertEquals(1,w.pendingCount());
        } finally {release.countDown();closer.join(10000);}
        assertFalse(closer.isAlive()); assertEquals(List.of(first),seen); assertEquals(0,w.pendingCount());
    }
    @Test void pendingSumOverflowDoesNotTransferTheIncomingItem() {
        var entered=new CountDownLatch(1); var release=new CountDownLatch(1);
        var w=new DestructionPacingPolicy.AsyncBufferDestroyer<Object>(x->{entered.countDown();await(release);},null,"overflow");
        try {
            assertTrue(w.submitBatch(List.of(new Object()),new long[]{Long.MAX_VALUE},Long.MAX_VALUE)); await(entered);
            assertThrows(IllegalArgumentException.class, () -> w.submitBatch(List.of(new Object()),new long[]{1},Long.MAX_VALUE));
            assertEquals(1,w.pendingCount()); assertEquals(Long.MAX_VALUE,w.pendingBytes());
        } finally {release.countDown();w.close();}
    }


    @Test @Timeout(15)
    void oversizedSingleBufferIsAdmittedAndCountedWithoutImpossibleWait() {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var w = new DestructionPacingPolicy.AsyncBufferDestroyer<Object>(x -> { entered.countDown(); await(release); }, null, "oversize");
        try {
            assertTrue(w.submitBatch(List.of(new Object()), new long[]{700}, 256));
            await(entered);
            assertEquals(700, w.pendingBytes());
            assertEquals(444, w.snapshot().maxOvershootBytes());
            assertEquals(1, w.snapshot().overshootAdmissions());
        } finally { release.countDown(); w.close(); }
        assertEquals(0, w.snapshot().inFlightBytes());
        assertEquals(0, w.snapshot().queuedBytes());
    }

    @Test @Timeout(15)
    void workerCannotWaitOnItsOwnOversizedItem() {
        var result = new AtomicReference<Boolean>();
        @SuppressWarnings("unchecked") var ref = (DestructionPacingPolicy.AsyncBufferDestroyer<Object>[]) new DestructionPacingPolicy.AsyncBufferDestroyer<?>[1];
        ref[0] = new DestructionPacingPolicy.AsyncBufferDestroyer<>(x ->
                result.set(ref[0].submitBatch(List.of(new Object()), new long[]{1}, 1)), null, "self-submit");
        try {
            assertTrue(ref[0].submitBatch(List.of(new Object()),new long[]{2},1));
            ref[0].drainAndWait();
            assertEquals(Boolean.FALSE,result.get());
        } finally { ref[0].close(); }
    }

    @Test @Timeout(15)
    void ownedConflictIdentifiesEveryWorkerOwnedResourceAndTransfersNothingElse() {
        Object first = new Object(), second = new Object(), newItem = new Object();
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var seen = Collections.synchronizedList(new ArrayList<Object>());
        var w = new DestructionPacingPolicy.AsyncBufferDestroyer<Object>(x -> {
            entered.countDown(); await(release); seen.add(x);
        }, null, "owned-conflict");
        try {
            assertTrue(w.submitBatch(List.of(first, second),new long[]{1,1},100)); await(entered);
            var error = assertThrows(DestructionPacingPolicy.AsyncBufferDestroyer.AlreadyOwnedException.class,
                    () -> w.submitBatch(List.of(newItem, first, second),new long[]{1,1,1},100));
            assertEquals(2,error.identities().size());
            assertSame(first,error.identities().get(0)); assertSame(second,error.identities().get(1));
            assertEquals(2,w.pendingCount());
        } finally { release.countDown(); w.close(); }
        assertEquals(List.of(first,second),seen); assertFalse(seen.contains(newItem));
    }
}
