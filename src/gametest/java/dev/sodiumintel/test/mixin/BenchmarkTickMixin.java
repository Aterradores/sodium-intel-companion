package dev.sodiumintel.test.mixin;

import dev.sodiumintel.test.AnvBench;
import java.util.concurrent.Semaphore;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fabric client game tests 6.0.14 normally wait for the server at each client tick.
 * During a timed hands-off interval the test thread waits at its original barrier.
 * Both game threads run their own ticks, then rejoin at the next complete boundary.
 * No test tasks may be scheduled during this interval. The mod JAR excludes this mixin.
 */
@Mixin(targets = "net.fabricmc.fabric.impl.client.gametest.threading.ThreadingImpl", remap = false)
abstract class BenchmarkTickMixin {
    @Shadow @Final public static Semaphore CLIENT_SEMAPHORE;
    @Shadow @Final public static Semaphore SERVER_SEMAPHORE;
    @Unique private static final boolean ANV$FREE = Boolean.getBoolean("sodiumintel.anv_independent");
    @Unique private static final ThreadLocal<Boolean> ANV$PAIRED = new ThreadLocal<>();

    @Inject(method = "enterPhase", at = @At("HEAD"), cancellable = true)
    private static void independentTicks(int phase, CallbackInfo callback) {
        if (!ANV$FREE) return;
        if (phase == 0 && ANV$PAIRED.get() != null) {
            ANV$PAIRED.remove();
            callback.cancel();
        } else if (phase == 1 && System.nanoTime() < AnvBench.freeUntil) {
            Thread thread = Thread.currentThread();
            if (thread == AnvBench.clientThread) CLIENT_SEMAPHORE.release();
            else if (thread == AnvBench.serverThread) SERVER_SEMAPHORE.release();
            else return;
            ANV$PAIRED.set(Boolean.TRUE);
            callback.cancel();
        }
    }
}
