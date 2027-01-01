package dev.sodiumintel;

import dev.sodiumintel.mixin.IntelMixinPlugin;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

class PipelineCacheBoundaryTest {
    @Test
    void diagnosticsNeverSubstituteOrTouchVkPipelineCache() throws IOException {
        // Check the compiled hooks including injector annotations and string/reflection targets.
        for (String path : List.of("VulkanPipelineCacheBridge", "mixin/VulkanDevicePipelineCacheMixin",
                "mixin/VulkanRenderPipelineMixin", "mixin/IrisGraphicsPipelineTimingMixin",
                "mixin/IrisComputePipelineTimingMixin", "mixin/IrisMipmapPipelineTimingMixin")) {
            try (var stream = getClass().getResourceAsStream(path + ".class")) {
                assertNotNull(stream, path);
                String bytes = new String(stream.readAllBytes(), StandardCharsets.ISO_8859_1);
                for (String forbidden : List.of("vkCreatePipelineCache", "vkDestroyPipelineCache",
                        "vkGetPipelineCacheData", "vkMergePipelineCaches", "iris$getPipelineCache",
                        "injection/ModifyArg", "primaryRenderPearlCache", "PipelineCachePolicy")) {
                    assertFalse(bytes.contains(forbidden), path + " references " + forbidden);
                }
            }
        }
    }

    @Test
    void runtimePipelineHooksAreGatedByDiagnosticMode() throws IOException {
        var plan = new DriverPlan(IntelSettings.Mode.WINDOWS_WDDM, java.util.EnumSet.allOf(DriverPlan.Feature.class));
        var plugin = new IntelMixinPlugin(plan, ignored -> {}, id -> null);
        try (var stream = getClass().getResourceAsStream("/sodium-intel.mixins.json")) {
            assertNotNull(stream);
            String json = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            for (String name : List.of("VulkanDevicePipelineCacheMixin", "VulkanRenderPipelineMixin")) {
                assertTrue(json.contains("\"" + name + "\""), name);
                assertEquals(Boolean.getBoolean("sodiumintel.diagnostics"),
                        plugin.shouldApplyMixin("unused", "dev.sodiumintel.mixin." + name), name);
            }
        }
    }

    @Test
    void compilationSamplesStayCoherentAcrossProducers() throws Exception {
        var totals = new VulkanPipelineCacheBridge.Totals();
        totals.record(-1);
        try (var workers = Executors.newFixedThreadPool(3)) {
            var futures = new java.util.ArrayList<Future<?>>();
            for (int i = 0; i < 3; i++) {
                futures.add(workers.submit(() -> {
                    for (int n = 0; n < 1_000; n++) {
                        totals.record(500);
                        var sample = totals.snapshot();
                        assertEquals(sample.calls() * 500, sample.nanos());
                    }
                }));
            }
            for (var future : futures) future.get();
        }
        assertEquals(3_000, totals.snapshot().calls());
        assertEquals("1.50", totals.snapshot().millis());
    }
}
