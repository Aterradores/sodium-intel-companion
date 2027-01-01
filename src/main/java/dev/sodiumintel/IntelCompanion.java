package dev.sodiumintel;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static dev.sodiumintel.DriverPlan.Feature.*;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public final class IntelCompanion implements ClientModInitializer {
    public static final String ID = "sodium_intel";
    public static final Logger LOGGER = LoggerFactory.getLogger("Sodium Intel Companion");

    @Override
    public void onInitializeClient() {
        // Iris may compile shaders before CLIENT_STARTED probes the actual device.
        WindPausePolicy.configure(IntelSettings.startup().has(WIND_PAUSE));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                literal("sodiumintel")
                        .then(literal("status").executes(context -> {
                            var profile = IntelHardware.current();
                            context.getSource().sendFeedback(Component.translatable("sodium_intel.status",
                                    profile.name(), profile.backend(), profile.driver(), profile.summary(),
                                    profile.persistentMapping(), vulkanTransfers(), workerHeadroom()));
                            if (IntelHardware.allows(ANV_INPUT_PACING)) {
                                var timing = AnvFramePacer.totals();
                                context.getSource().sendFeedback(Component.translatable("sodium_intel.status.input",
                                        timing.frames(), timing.meanMicros()));
                                if (AnvFramePacer.mixedFrames() > 0) {
                                    context.getSource().sendFeedback(Component.translatable("sodium_intel.status.mixed",
                                            AnvFramePacer.mixedFrames()));
                                }
                            }
                            if (IntelHardware.allows(ANV_GPU_ECO)) {
                                context.getSource().sendFeedback(Component.translatable("sodium_intel.status.eco",
                                        AnvFramePacer.ecoFrames()));
                            }
                            return 1;
                        }))
                        .then(literal("gpu")
                                .then(literal("start").then(argument("seconds", IntegerArgumentType.integer(1, 240))
                                        .executes(c -> GpuCapture.command(c.getSource(),"start",IntegerArgumentType.getInteger(c,"seconds")))))
                                .then(literal("status").executes(c -> GpuCapture.command(c.getSource(),"status",0)))
                                .then(literal("report").executes(c -> GpuCapture.command(c.getSource(),"report",0)))
                                .then(literal("stop").executes(c -> GpuCapture.command(c.getSource(),"stop",0))))
                        .then(literal("capture")
                                .then(literal("start")
                                        .executes(context -> FrameCapture.start(context.getSource(), 60))
                                        .then(argument("seconds", IntegerArgumentType.integer(5, 120))
                                                .executes(context -> FrameCapture.start(context.getSource(),
                                                        IntegerArgumentType.getInteger(context, "seconds")))))
                                .then(literal("stop").executes(context -> FrameCapture.stop(context.getSource()))))));
        ClientLifecycleEvents.CLIENT_STARTED.register(client -> IntelHardware.current());
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            if (AnvFramePacer.mixedFrames() > 0) {
                LOGGER.info("ANV coordinated input · mixed={} paced={}", AnvFramePacer.mixedFrames(),
                        AnvFramePacer.totals().frames());
            }
            PatrixSpriteLookup.reportVerification();
            DrawUniformAudit.report();
            CpuAudit.report();
            TerrainBarrierBridge.logDiagnostics();
            FrameCapture.onShutdown();
            if (GpuCapture.ENABLED) GpuCapture.stop();
            WddmDestructionBridge.drainOnWorldUnload();
        });
    }

    static void logDriverPlan(IntelHardware.Profile profile, DriverPlan plan) {
        var startup = IntelSettings.startup();
        LOGGER.info("Driver configured={} startup={} effective={} branch={} meshMemory={} workerHeadroom={} allowed={} off={} omittedByProfile({})={}",
                IntelSettings.initial().mode(), startup.mode(), plan.mode(), profile.driverBranch(),
                plan.has(MESH_MEMORY) && profile.persistentMapping() && IntelSettings.values().pacing(),
                workerHeadroom(), plan.enabled(), plan.disabled(), IntelSettings.omittedMixins().size(), IntelSettings.omittedMixins());
        if (startup.mode() != plan.mode()) {
            LOGGER.warn("Driver differs from startup prediction. Missing hooks stay disabled. Select {} and restart.", plan.mode());
        }
    }

    public static boolean vulkanTransfers() {
        return IntelSettings.values().pacing() && IntelHardware.transferAllowed(MAPPED_STAGING);
    }

    public static boolean terrainMemory() {
        return IntelSettings.values().pacing() && IntelSettings.startup().has(MESH_MEMORY)
                && IntelHardware.transferAllowed(MESH_MEMORY);
    }

    public static boolean copyBarrierBatching() {
        return IntelSettings.values().pacing() && IntelHardware.transferAllowed(TERRAIN_BARRIERS)
                && !Boolean.getBoolean("sodiumintel.disableCopyBarrierBatching");
    }

    public static boolean arenaCopyBatching() {
        return copyBarrierBatching() && !Boolean.getBoolean("sodiumintel.disableArenaCopyBatching");
    }

    public static boolean wddmBufferLifecycleOptimization() {
        if (!IntelSettings.values().pacing()) return false;
        return IntelHardware.currentAllows(WDDM_DESTRUCTION);
    }

    public static boolean compositePassElision() {
        return IntelHardware.currentAllows(COMPOSITE_ELISION)
                && !Boolean.getBoolean("sodiumintel.disableCompositePassElision");
    }

    public static boolean workerHeadroom() {
        return IntelSettings.values().workerHeadroom();
    }
}
