package dev.sodiumintel.test;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.backend.vulkan.VulkanRenderPass;
import dev.sodiumintel.FrameCapture;
import dev.sodiumintel.IntelCompanion;
import dev.sodiumintel.IntelHardware;
import dev.sodiumintel.StagingBufferOwner;
import dev.sodiumintel.mixin.MappedStagingAccess;
import dev.sodiumintel.mixin.MojangStagingAccess;
import net.caffeinemc.mods.sodium.client.gpu.arena.staging.MojangStagingBuffer;
import net.caffeinemc.mods.sodium.client.gpu.arena.staging.StagingBuffer;
import net.caffeinemc.mods.sodium.client.render.SodiumWorldRenderer;
import net.caffeinemc.mods.sodium.client.render.chunk.RenderSectionManager;
import net.caffeinemc.mods.sodium.client.render.chunk.region.RenderRegionManager;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

public final class IntelClientSmokeTest implements FabricClientGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("Sodium Intel Client Tests");
    private static final String PACK_NAME = "intel-smoke-pack";
    private static final String PACK_ID = "file/" + PACK_NAME;
    private static final Identifier TEXTURE = Identifier.withDefaultNamespace("textures/block/diamond_block.png");

    @Override
    public void runTest(ClientGameTestContext context) {
        String expectedApi = System.getProperty("sodiumintel.test.backend", "vulkan");
        boolean expectShader = Boolean.getBoolean("sodiumintel.test.shader");
        boolean hasAddon = FabricLoader.getInstance().isModLoaded("sodium_intel");
        if (hasAddon == Boolean.getBoolean("sodiumintel.test.withoutAddon")) {
            throw new AssertionError("Unexpected Sodium Intel loading state");
        }
        var device = context.computeOnClient(client -> RenderSystem.getDevice().getDeviceInfo());
        if (!device.backendName().toLowerCase(Locale.ROOT).contains(expectedApi)) {
            throw new AssertionError("Expected " + expectedApi + " but started " + device.backendName());
        }
        if (hasAddon && device.vendorName().equalsIgnoreCase("intel")) {
            var profile = context.computeOnClient(client -> IntelHardware.current());
            if (!profile.intel() || (device.backendName().toLowerCase(Locale.ROOT).contains("vulkan") && !profile.intelVulkan())) {
                throw new AssertionError("Sodium Intel did not recognize the active Intel GPU: " + profile.summary());
            }
            if (profile.unifiedMemory() && profile.discreteVram()) {
                throw new AssertionError("Intel profile cannot be both UMA and discrete VRAM: " + profile.summary());
            }
            LOGGER.info("Verified Intel hardware profile: {}", profile.summary());
        }
        if (hasAddon && device.backendName().toLowerCase(Locale.ROOT).contains("vulkan")) {
            context.runOnClient(client -> {
                boolean diagnosticMethodsPresent = Stream.of(VulkanRenderPass.class.getDeclaredMethods())
                        .anyMatch(method -> method.getName().contains("sodiumIntel$diagnose"));
                boolean diagnosticsEnabled = Boolean.getBoolean("sodiumintel.diagnostics");
                if (diagnosticMethodsPresent != diagnosticsEnabled) {
                    throw new AssertionError("Vulkan diagnostic methods present=" + diagnosticMethodsPresent
                            + ", expected diagnostics=" + diagnosticsEnabled);
                }
                LOGGER.info("Verified optional Vulkan diagnostic methods present={}", diagnosticMethodsPresent);
            });
        }

        if (Boolean.getBoolean("sodiumintel.test.unsupportedIris")) {
            var iris = FabricLoader.getInstance().getModContainer("iris").orElseThrow();
            String actual = iris.getMetadata().getVersion().getFriendlyString();
            if (!actual.equals("1.11.7+mc26.3")) throw new AssertionError("Unexpected real Iris version " + actual);
            var selector = new dev.sodiumintel.mixin.IntelMixinPlugin();
            for (String name : List.of("MakeUpShaderCompilerMixin", "IrisGraphicsPipelineTimingMixin", "IrisComputePipelineTimingMixin", "IrisMipmapPipelineTimingMixin")) {
                if (selector.shouldApplyMixin("unused", "dev.sodiumintel.mixin." + name))
                    throw new AssertionError("Unsupported Iris selected " + name);
            }
            try {
                Class<?> compiler = Class.forName("net.irisshaders.iris.vulkan.VulkanShaderCompiler");
                if (Stream.of(compiler.getDeclaredMethods()).anyMatch(method -> method.getName().contains("sodiumIntel$skipInactiveMakeUpAo")))
                    throw new AssertionError("MakeUp shader hook applied for unsupported Iris");
            } catch (ClassNotFoundException absentCompiler) { LOGGER.info("Unsupported Iris has no compatible compiler class"); }
            LOGGER.info("Verified real unsupported Iris {} skips version-specific hooks", actual);
        }

        Path resourcepacks = context.computeOnClient(Minecraft::getResourcePackDirectory);
        createResourcePack(resourcepacks.resolve(PACK_NAME));
        var initialReload = context.computeOnClient(client -> {
            var repository = client.getResourcePackRepository();
            repository.reload();
            if (!repository.getSelectedIds().contains(PACK_ID) && !repository.addPack(PACK_ID)) {
                throw new AssertionError("Test resource pack was not accepted by Minecraft");
            }
            return client.reloadResourcePacks();
        });
        context.waitFor(client -> initialReload.isDone(), 1_200);
        initialReload.join();
        context.runOnClient(IntelClientSmokeTest::assertTestTexture);

        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender(1_200);
            BlockPos block = context.computeOnClient(client -> client.player.blockPosition().below());
            world.getServer().runOnServer(server -> {
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
                for (int x = -2; x <= 2; x++) {
                    for (int z = -2; z <= 2; z++) {
                        server.overworld().setBlockAndUpdate(block.offset(x, 0, z), Blocks.DIAMOND_BLOCK.defaultBlockState());
                    }
                }
                server.overworld().setBlockAndUpdate(block.offset(1, 1, 1), Blocks.GLASS.defaultBlockState());
            });
            context.waitFor(client -> client.level.getBlockState(block).is(Blocks.DIAMOND_BLOCK), 200);
            context.runOnClient(client -> {
                client.player.setYRot(0);
                client.player.setXRot(55);
            });
            world.getConnection().waitForChunksRender(false, 1_200);
            if (expectShader) {
                context.waitFor(client -> shaderInUse(), 400);
            }
            context.waitTicks(15);
            context.takeScreenshot("intel-" + expectedApi + (expectShader ? "-iris" : "-sodium"));

            var worldReload = context.computeOnClient(Minecraft::reloadResourcePacks);
            context.waitFor(client -> worldReload.isDone(), 1_200);
            worldReload.join();
            world.getConnection().waitForChunksRender(false, 1_200);
            context.runOnClient(IntelClientSmokeTest::assertTestTexture);
            if (expectShader) {
                context.waitFor(client -> shaderInUse(), 400);
            }
            if (hasAddon && context.computeOnClient(client -> IntelCompanion.vulkanTransfers())) {
                context.runOnClient(client -> StagingBufferChecks.verifySingleCopyConsolidation());
                context.runOnClient(client -> MeshBufferChecks.verifyInitialCapacityAndGrowth());
                context.runOnClient(MeshTimeBufferChecks::verifyJumpResizeAndPreservedData);
                context.runOnClient(client -> FaceCullingCacheChecks.verifyMarginChangesAndIndependentLists());
                verifyIdleStagingReuse(context);
                world.getConnection().waitForChunksRender(false, 1_200);
                context.runOnClient(IntelClientSmokeTest::assertTestTexture);
                if (expectShader) context.waitFor(client -> shaderInUse(), 400);
            }
            // Controlled test world only; exercise resize and two dimension transitions.
            context.runOnClient(client -> client.getWindow().setWindowed(800, 600));
            context.waitTicks(5);
            context.runOnClient(client -> client.getWindow().setWindowed(960, 540));
            for (int cycle = 0; cycle < 2; cycle++) {
                world.getServer().runOnServer(server -> server.getCommands().performPrefixedCommand(
                        server.createCommandSourceStack(), "execute as Player0 in minecraft:the_nether run tp @s 0 100 0"));
                context.waitFor(client -> client.level != null && client.level.dimension() == net.minecraft.world.level.Level.NETHER, 1200);
                world.getConnection().waitForChunksRender(false, 1200);
                world.getServer().runOnServer(server -> server.getCommands().performPrefixedCommand(
                        server.createCommandSourceStack(), "execute as Player0 in minecraft:overworld run tp @s 64 100 64"));
                context.waitFor(client -> client.level != null && client.level.dimension() == net.minecraft.world.level.Level.OVERWORLD, 1200);
                world.getConnection().waitForChunksRender(false, 1200);
            }
            LOGGER.info("Verified two dimension round trips, teleports, and resize");
            if (hasAddon && context.computeOnClient(Minecraft::isWindowActive)) {
                verifyFrameCapture(context);
            }

            LOGGER.info("Smoke test verified {}, GPU {}, addon {}, Iris shaders {}, loaded external resource pack and in-world reload",
                    device.backendName(), device.name(), hasAddon, expectShader);
        }
    }

    private static void verifyIdleStagingReuse(ClientGameTestContext context) {
        var oldManager = context.computeOnClient(client -> sectionManager());
        var oldStaging = context.computeOnClient(client -> stagingBuffer(oldManager));
        if (!(oldStaging instanceof MojangStagingBuffer mojang)) {
            throw new AssertionError("Expected Sodium's mapped staging buffer");
        }
        var mapped = (MappedStagingAccess) ((MojangStagingAccess) mojang).sodiumIntel$mapped();
        if (context.computeOnClient(client -> ((StagingBufferOwner) mapped).sodiumIntel$ownerDevice()
                != RenderSystem.getDevice())) {
            throw new AssertionError("The mapped staging buffer must belong to the active Vulkan device");
        }
        context.waitFor(client -> mapped.sodiumIntel$remaining() == mapped.sodiumIntel$capacity()
                && mapped.sodiumIntel$pendingCopies().isEmpty(), 400);
        context.runOnClient(client -> client.levelExtractor.allChanged());
        context.waitFor(client -> sectionManager() != oldManager, 400);
        var newStaging = context.computeOnClient(client -> stagingBuffer(sectionManager()));
        if (newStaging != oldStaging) throw new AssertionError("The idle staging buffer should be reused after renderer reload");
        LOGGER.info("Verified that a new terrain renderer reused the same idle {}-byte Vulkan staging buffer", mapped.sodiumIntel$capacity());
    }

    private static RenderSectionManager sectionManager() {
        return readField(SodiumWorldRenderer.class, SodiumWorldRenderer.instance(), "renderSectionManager", RenderSectionManager.class);
    }

    private static StagingBuffer stagingBuffer(RenderSectionManager manager) {
        return readField(RenderSectionManager.class, manager, "regions", RenderRegionManager.class).getStagingBuffer();
    }

    private static <T> T readField(Class<?> owner, Object instance, String name, Class<T> fieldType) {
        try {
            var field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return fieldType.cast(field.get(instance));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("Could not read Sodium test state " + name, error);
        }
    }

    private static void verifyFrameCapture(ClientGameTestContext context) {
        Path captures = context.computeOnClient(client -> client.gameDirectory.toPath().resolve("sodium-intel-captures"));
        var original = csvFiles(captures);
        context.runOnClient(client -> client.player.connection.sendCommand("sodiumintel capture start 5"));
        context.waitFor(client -> FrameCapture.isActive(), 80);
        context.waitFor(client -> !FrameCapture.isActive(), 400);
        context.waitFor(client -> csvFiles(captures).size() > original.size(), 80);
        Path created = csvFiles(captures).stream().filter(path -> !original.contains(path)).findFirst().orElseThrow();
        try (Stream<String> lines = Files.lines(created)) {
            List<String> head = lines.limit(2).toList();
            if (head.size() < 2) throw new AssertionError("Capture file has no frame samples");
            String header = head.getFirst();
            if (!header.contains("intel_architecture,intel_driver_branch,wddm_driver,gc_count,gc_pause_ms")) {
                throw new AssertionError("Capture CSV missing Intel/GC telemetry columns: " + header);
            }
        } catch (IOException error) {
            throw new AssertionError("Could not read capture file", error);
        }
    }

    private static List<Path> csvFiles(Path directory) {
        if (!Files.isDirectory(directory)) return List.of();
        try (var files = Files.list(directory)) {
            return files.filter(path -> path.getFileName().toString().endsWith(".csv")).toList();
        } catch (IOException error) {
            throw new AssertionError("Could not list capture files", error);
        }
    }

    private static void assertTestTexture(Minecraft client) {
        String source = client.getResourceManager().getResource(TEXTURE).orElseThrow().sourcePackId();
        if (!source.equals(PACK_ID)) throw new AssertionError("External texture came from " + source);
    }

    private static boolean shaderInUse() {
        try {
            Class<?> api = Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            return (boolean) api.getMethod("isShaderPackInUse").invoke(api.getMethod("getInstance").invoke(null));
        } catch (ReflectiveOperationException error) {
            throw new AssertionError("Iris API unavailable", error);
        }
    }

    private static void createResourcePack(Path pack) {
        try {
            Path texture = pack.resolve("assets/minecraft/" + TEXTURE.getPath());
            Files.createDirectories(texture.getParent());
            Files.writeString(pack.resolve("pack.mcmeta"), """
                    { "pack": { "description": "Test texture for Sodium Intel", "min_format": [97, 1], "max_format": [97, 1] } }
                    """);
            var image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    image.setRGB(x, y, (x / 4 + y / 4) % 2 == 0 ? 0x21ecfc : 0xff9722);
                }
            }
            ImageIO.write(image, "png", texture.toFile());
        } catch (IOException error) {
            throw new AssertionError("Could not create external resource pack fixture", error);
        }
    }
}
