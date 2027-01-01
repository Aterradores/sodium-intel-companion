package dev.sodiumintel.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.sodiumintel.CpuAudit;
import it.unimi.dsi.fastutil.objects.Object2LongOpenHashMap;
import java.util.List;
import net.irisshaders.iris.vulkan.VulkanRenderPassCache.Attachment;
import net.irisshaders.iris.vulkan.VulkanRenderPassCache.Key;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import static org.junit.jupiter.api.Assertions.*;

class AnvRenderPassKeysMixinTest {
    private final AnvRenderPassKeysMixin hook = new AnvRenderPassKeysMixin() {
        @Override boolean sodiumIntel$reuseEnabled() { return true; }
    };
    private final Object2LongOpenHashMap<Key> live = new Object2LongOpenHashMap<>();
    private final Key key = new Key(List.of(new Attachment(7, 2, 5)), new Attachment(9, 1, 1));
    private final int[] formats = {7}, loads = {2};

    @BeforeEach
    void attachIrisMap() throws ReflectiveOperationException {
        var field = AnvRenderPassKeysMixin.class.getDeclaredField("renderPasses");
        field.setAccessible(true);
        field.set(hook, live);
        live.defaultReturnValue(-1L);
    }

    private long remember(Key requested, Operation<Long> original) {
        return hook.sodiumIntel$remember(live, requested, ignored -> 71L, original, formats, 9, loads, 1, 5);
    }

    private CallbackInfoReturnable<Long> lookup() {
        var result = new CallbackInfoReturnable<Long>("get", true);
        hook.sodiumIntel$lookup(formats, 9, loads, 1, 5, result);
        return result;
    }

    @Test
    void thrownNullAndMissingPassesCannotSeedEvenIfMapLaterContainsTheKey() {
        var error = new IllegalStateException("creation failed");
        assertSame(error, assertThrows(IllegalStateException.class, () -> remember(key, args -> { throw error; })));
        live.put(key, 42L);
        assertFalse(lookup().isCancelled());
        assertEquals(-1L, remember(key, args -> null));
        assertFalse(lookup().isCancelled());
        assertEquals(0L, remember(key, args -> 0L));
        assertFalse(lookup().isCancelled());
        assertEquals(-1L, remember(key, args -> -1L));
        assertFalse(lookup().isCancelled());
    }

    @Test
    void onlySuccessfulReturnPublishesAndAuditStillTakesTheFastPath() {
        assertEquals(71L, remember(key, args -> {
            assertSame(live, args[0]);
            assertSame(key, args[1]);
            live.put(key, 71L);
            assertFalse(lookup().isCancelled());
            return 71L;
        }));
        var hit = lookup();
        assertTrue(hit.isCancelled());
        assertEquals(71L, hit.getReturnValueJ());
        live.put(key, 72L);
        assertEquals(72L, lookup().getReturnValueJ());
        live.removeLong(key);
        assertFalse(lookup().isCancelled());
    }

    @Test
    void auditFallsBackToIrisIfRealAttachmentsDiffer() {
        Key wrong = new Key(List.of(new Attachment(7, 2, 3)), key.depth());
        live.put(wrong, 71L);
        remember(wrong, args -> 71L);
        assertEquals(!CpuAudit.ENABLED, lookup().isCancelled());
    }
}
