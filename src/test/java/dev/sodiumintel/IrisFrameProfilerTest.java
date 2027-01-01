package dev.sodiumintel;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static dev.sodiumintel.IrisFrameProfiler.Kind.BIND;
import static dev.sodiumintel.IrisFrameProfiler.Kind.CLEAR;
import static org.junit.jupiter.api.Assertions.*;

class IrisFrameProfilerTest {
    @Test
    void dropsFirstPartialFrameAndEveryIneligibleBoundary() {
        var capture = new IrisFrameProfiler();
        for (int i = 0; i < 3; i++) {
            var sample = capture.current();
            assertTrue(sample.enter(BIND));
            sample.exit(BIND, 300, true);
            assertNull(capture.rotate(false));
        }
        var sample = capture.current();
        assertTrue(sample.enter(CLEAR));
        sample.exit(CLEAR, 17, true);
        assertEquals(",0,0,1,17", capture.rotate(true).csvSuffix());
        capture.close();
        assertEquals("captured_frames=1 discarded_frames=3 iris_binding_calls=0 iris_binding_elapsed_ns=0 "
                + "iris_clear_calls=1 iris_clear_elapsed_ns=17 all_bind_entries=3 all_clear_entries=1 "
                + "all_incomplete_at_boundary=0 all_failed=0", capture.report());
    }

    @Test
    void nestedCallsAreIndependentAndFailuresDoNotPoisonLaterCalls() {
        var capture = new IrisFrameProfiler();
        var frame = capture.current();
        assertTrue(frame.enter(BIND));
        assertTrue(frame.enter(BIND));
        frame.exit(BIND, 2, true);
        assertTrue(frame.enter(CLEAR));
        frame.exit(CLEAR, 6, false);
        frame.exit(BIND, 20, true);
        assertTrue(frame.enter(CLEAR));
        frame.exit(CLEAR, 8, true);
        assertEquals(",2,22,1,8", capture.rotate(true).csvSuffix());
        capture.close();
        assertTrue(capture.report().endsWith("all_incomplete_at_boundary=0 all_failed=1"));
    }

    @Test
    void workerCrossingFrameAndSessionCannotWriteIntoEither() throws Exception {
        var capture = new IrisFrameProfiler();
        var before = capture.current();
        var entered = new CountDownLatch(1);
        var finish = new CountDownLatch(1);
        try (var workers = Executors.newSingleThreadExecutor()) {
            var task = workers.submit(() -> {
                assertTrue(before.enter(BIND));
                entered.countDown();
                assertTrue(finish.await(5, TimeUnit.SECONDS));
                before.exit(BIND, 800, true);
                assertFalse(before.enter(CLEAR));
                return null;
            });
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            var recorded = capture.rotate(true);
            assertFalse(before.enter(BIND));
            var pending = capture.current();
            assertTrue(pending.enter(CLEAR));
            capture.close();
            assertNull(capture.current());
            var restarted = new IrisFrameProfiler();
            finish.countDown();
            task.get(5, TimeUnit.SECONDS);
            pending.exit(CLEAR, 830, true);
            assertEquals(",0,0,0,0", recorded.csvSuffix());
            assertEquals(",0,0,0,0", restarted.rotate(true).csvSuffix());
            assertTrue(capture.report().contains("all_incomplete_at_boundary=2 "));
            restarted.close();
        }
    }

    @Test
    void recordsConcurrentCallsWithMatchingElapsedTimeAndCount() throws Exception {
        var capture = new IrisFrameProfiler();
        var sample = capture.current();
        try (var workers = Executors.newFixedThreadPool(4)) {
            var tasks = new java.util.ArrayList<java.util.concurrent.Future<?>>();
            for (int i = 0; i < 4; i++) {
                var kind = i % 2 == 0 ? BIND : CLEAR;
                tasks.add(workers.submit(() -> {
                    for (int j = 0; j < 1000; j++) {
                        assertTrue(sample.enter(kind));
                        sample.exit(kind, kind == BIND ? 7 : 11, true);
                    }
                }));
            }
            for (var task : tasks) task.get(5, TimeUnit.SECONDS);
        }
        assertEquals(",2000,14000,2000,22000", capture.rotate(true).csvSuffix());
        assertEquals(",0,0,0,0", capture.rotate(true).csvSuffix());
        capture.close();
    }

    @Test
    void profilerClassesAreRegisteredOnceAndUseExactDescriptors() throws IOException {
        var json = JsonParser.parseString(new String(resource("/sodium-intel.mixins.json"), StandardCharsets.UTF_8))
                .getAsJsonObject();
        assertEquals("dev.sodiumintel.mixin.IntelMixinPlugin", json.get("plugin").getAsString());
        var config = json.getAsJsonArray("client").asList().stream().map(e -> e.getAsString()).toList();
        checkMixin(config, "IrisBindProfileMixin",
                "bind(Lorg/lwjgl/vulkan/VkCommandBuffer;JILnet/irisshaders/iris/uniforms/buffer/DrawUniforms;)V");
        checkMixin(config, "IrisClearProfileMixin", "clear(Lorg/joml/Vector4f;I)V");
    }

    private static void checkMixin(List<String> config, String mixin, String descriptor) throws IOException {
        assertEquals(1, Collections.frequency(config, mixin));
        var node = new ClassNode();
        new ClassReader(resource("/dev/sodiumintel/mixin/" + mixin + ".class")).accept(node, ClassReader.SKIP_CODE);
        var method = node.methods.stream().filter(m -> m.name.startsWith("sodiumIntel$profile")).findFirst().orElseThrow();
        var wrap = method.visibleAnnotations.stream()
                .filter(a -> a.desc.equals("Lcom/llamalad7/mixinextras/injector/wrapmethod/WrapMethod;"))
                .findFirst().orElseThrow();
        assertEquals(List.of(descriptor), wrap.values.get(wrap.values.indexOf("method") + 1));
        assertEquals(1, wrap.values.get(wrap.values.indexOf("require") + 1));
    }

    private static byte[] resource(String path) throws IOException {
        try (var stream = IrisFrameProfilerTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, path);
            return stream.readAllBytes();
        }
    }
}
