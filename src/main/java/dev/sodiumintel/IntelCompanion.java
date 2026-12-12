package dev.sodiumintel;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

public final class IntelCompanion implements ClientModInitializer {
    public static final String ID = "sodium_intel";
    public static final Logger LOGGER = LoggerFactory.getLogger("Sodium Intel Companion");

    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                literal("sodiumintel")
                        .then(literal("status").executes(context -> {
                            var profile = IntelHardware.current();
                            context.getSource().sendFeedback(Component.translatable("sodium_intel.status",
                                    profile.name(), profile.backend(), profile.driver(), profile.summary(),
                                    profile.persistentMapping(), vulkanTransfers(), workerHeadroom()));
                            return 1;
                        }))
                        .then(literal("capture")
                                .then(literal("start")
                                        .executes(context -> FrameCapture.start(context.getSource(), 60))
                                        .then(argument("seconds", IntegerArgumentType.integer(5, 120))
                                                .executes(context -> FrameCapture.start(context.getSource(),
                                                        IntegerArgumentType.getInteger(context, "seconds")))))
                                .then(literal("stop").executes(context -> FrameCapture.stop(context.getSource()))))));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            DrawUniformAudit.report();
            CpuAudit.report();
            TerrainBarrierBridge.logDiagnostics();
            FrameCapture.onShutdown();
            WddmDestructionBridge.drainOnWorldUnload();
        });
        LOGGER.info("Terrain transfer optimizations available for Sodium on Intel Vulkan");
    }

    public static boolean vulkanTransfers() {
        if (!IntelSettings.values().pacing()) return false;
        var device = IntelHardware.current();
        return device.intelVulkan() && device.persistentMapping();
    }

    public static boolean copyBarrierBatching() {
        return vulkanTransfers() && !Boolean.getBoolean("sodiumintel.disableCopyBarrierBatching");
    }

    public static boolean wddmBufferLifecycleOptimization() {
        if (!IntelSettings.values().pacing()) return false;
        return IntelHardware.current().isWindowsWddm();
    }

    public static boolean workerHeadroom() {
        return IntelSettings.values().workerHeadroom();
    }
}
