package dev.sodiumintel.test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Random;
import java.time.Duration;
import jdk.jfr.Recording;
import java.util.regex.Pattern;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.slf4j.LoggerFactory;

/** Independent wall clock on the render thread, shared by the control and every candidate. */
public final class AnvBench {
    private static final boolean SHADERS = Boolean.getBoolean("sodiumintel.test.shader");
    private static final boolean VSYNC = Boolean.getBoolean("sodiumintel.anv_vsync");
    private static final boolean DESKTOP = Boolean.getBoolean("sodiumintel.anv_desktop");
    private static final int DISTANCE = property("anv_distance", 5, 2, 24);
    private static final int WARMUP = property("anv_warmup", 46, 3, 180);
    static final int SECONDS = property("anv_seconds", 60, 5, 300);
    public static final int CAP = property("anv_cap", 260, 10, 260);
    private static final boolean INDEPENDENT = Boolean.getBoolean("sodiumintel.anv_independent");
    public static volatile Thread clientThread;
    public static volatile Thread serverThread;
    public static volatile long freeUntil;

    private static final boolean UPDATES = Boolean.getBoolean("sodiumintel.anv_updates");
    static volatile boolean changingBlocks;
    // Leave a quarter second for the last batch to reach the client.
    private static final int TARGET_BATCHES = SECONDS * 4 - 1;
    private static int serverTicks, batches, changed;

    /** Disposable fixture only. Drive real network updates, meshing and uploads. */
    private static void installUpdates() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!changingBlocks || ++serverTicks % 5 != 0 || batches == TARGET_BATCHES) return;
            var block = (batches++ & 1) == 0 ? Blocks.GLASS : Blocks.OAK_PLANKS;
            for (int z = 23; z <= 39; z += 16) {
                for (int x = -23; x <= 25; x += 16) {
                    if (server.overworld().setBlock(new BlockPos(x, 84, z), block.defaultBlockState(), 18)) changed++;
                }
            }
        });
    }

    // Diagnostics only. No environment, process, network, file or system-property events.
    private static Recording startFlightRecorder() {
        if (!Boolean.getBoolean("sodiumintel.anv_jfr")) return null;
        var recording = new Recording();
        recording.enable("jdk.ExecutionSample").withPeriod(Duration.ofMillis(5));
        recording.enable("jdk.NativeMethodSample").withPeriod(Duration.ofMillis(10));
        recording.enable("jdk.ObjectAllocationSample").with("throttle", "400/s").withStackTrace();
        recording.enable("jdk.GCPhasePause");
        recording.enable("jdk.GarbageCollection");
        recording.start();
        return recording;
    }

    private static void freeRun(ClientGameTestContext ctx, int seconds) {
        // No game-test work or game state access from the test thread until both tick loops rejoin.
        ctx.runOnClient(mc -> freeUntil = System.nanoTime() + seconds * 1_000_000_000L);
        ctx.waitTick();
        if (System.nanoTime() < freeUntil) throw new AssertionError("Test tick barrier still active");
        freeUntil = 0;
    }

    private static int property(String key, int fallback, int min, int max) {
        int n = Integer.getInteger("sodiumintel." + key, fallback);
        if (n < min || n > max) throw new IllegalArgumentException(key + "=" + n);
        return n;
    }

    private static boolean shadersActive() {
        return FabricLoader.getInstance().isModLoaded("iris") && IntelClientSmokeTest.shaderInUse();
    }

    private static void camera(ClientGameTestContext ctx) {
        ctx.runOnClient(mc -> {
            var p = mc.player;
            var w = mc.getWindow();
            LoggerFactory.getLogger("ANV").info("camera={} yaw={} pitch={} time={} rain={} size={}x{} distance={} shaders={}",
                    p.position(), p.getYRot(), p.getXRot(), mc.level.getOverworldClockTime(), mc.level.isRaining(),
                    w.getWidth(), w.getHeight(), mc.options.renderDistance().get(), shadersActive());
            if (DESKTOP && (mc.options.cloudStatus().get() != CloudStatus.FANCY
                    || mc.options.cloudRange().get() != 64 || mc.options.maxAnisotropyBit().get() != 1
                    || mc.options.textureFiltering().get() != TextureFilteringMethod.NONE
                    || mc.options.mipmapLevels().get() != 4 || mc.options.guiScale().get() != 2
                    || mc.options.gamma().get() != 1.0 || mc.options.chunkSectionFadeInTime().get() != 0.75))
                throw new AssertionError("Desktop settings changed");
            if (p.getX() != .5 || p.getY() != 81 || p.getZ() != .5 || p.getYRot() != 0 || p.getXRot() != 9
                    || mc.level.getOverworldClockTime() != 4000 || mc.level.isRaining() || shadersActive() != SHADERS
                    || w.getWidth() != 1366 || w.getHeight() != 768 || mc.options.renderDistance().get() != DISTANCE
                    || mc.options.enableVsync().get() != VSYNC)
                throw new AssertionError("Invalid scene");
        });
    }

    public static void run(ClientGameTestContext ctx) {
        var dir = Path.of(System.getProperty("sodiumintel.anv_dir"));
        var log = LoggerFactory.getLogger("ANV");
        boolean probe = Boolean.getBoolean("sodiumintel.anv_probe");
        boolean profile = Boolean.getBoolean("sodiumintel.anv_profile");
        boolean control = Boolean.getBoolean("sodiumintel.test.withoutAddon");
        if (FabricLoader.getInstance().isModLoaded("sodium_intel") == control) throw new AssertionError("Addon mismatch");
        ctx.runOnClient(mc -> {
            var info = com.mojang.blaze3d.systems.RenderSystem.getDevice().getDeviceInfo();
            if (!info.backendName().equalsIgnoreCase("Vulkan") || !info.vendorName().equalsIgnoreCase("Intel")
                    || !info.driverInfo().contains("Mesa")) throw new AssertionError("Expected Intel Mesa Vulkan " + info);
            String pack = System.getProperty("sodiumintel.anv_patrix");
            if (pack != null) {
                for (String id : new String[]{"continuity", "entity_model_features", "entity_texture_features"}) {
                    if (!FabricLoader.getInstance().isModLoaded(id)) throw new AssertionError("Missing " + id);
                }
                var packs = mc.getResourceManager().listPacks().map(p -> p.packId()).toList();
                if (!packs.contains(pack)) throw new AssertionError("Missing Patrix in " + packs);
                log.info("Verified Patrix Basic with Continuity, ETF and EMF");
            }
            mc.options.enableVsync().set(VSYNC);
            mc.options.renderDistance().set(DISTANCE);
            mc.options.simulationDistance().set(Math.max(5, Math.min(6, DISTANCE)));
            if (DESKTOP) {
                // Fabric resets clouds, distance, anisotropy and section fade when it initializes.
                mc.options.cloudStatus().set(CloudStatus.FANCY);
                mc.options.cloudRange().set(64);
                mc.options.maxAnisotropyBit().set(1);
                mc.options.chunkSectionFadeInTime().set(0.75);
                mc.options.gamma().set(1.0);
            }
            log.info("Filtering={} anisotropyBit={} mipmaps={} vignette={} clouds={} sweep={}",
                    mc.options.textureFiltering().get(), mc.options.maxAnisotropyBit().get(),
                    mc.options.mipmapLevels().get(), mc.options.vignette().get(), mc.options.getCloudStatus(),
                    Boolean.getBoolean("sodiumintel.anv_sweep"));
            log.info("Test device={} driver={} iris={} cap={} pid={}", info.name(), info.driverInfo(),
                    FabricLoader.getInstance().isModLoaded("iris"), CAP, ProcessHandle.current().pid());
        });
        log.info("Maximum heap={} MiB", Runtime.getRuntime().maxMemory() >> 20);
        if (DESKTOP && Runtime.getRuntime().maxMemory() != (4096L << 20)) throw new AssertionError("Desktop heap mismatch");
        if (UPDATES) installUpdates();
        try (var world = ctx.worldBuilder().adjustSettings(s -> {
            s.setSeed("620363");
            s.setWorldType(s.getNormalPresetList().stream().filter(t -> t.preset().is(WorldPresets.FLAT)).findFirst().orElseThrow());
            s.setGenerateStructures(false);
        }).create()) {
            world.getServer().runOnServer(server -> {
                serverThread = Thread.currentThread();
                var level = server.overworld();
                level.noSave = true; // Disposable fixture. Keep the client and its caches across runs.
                var rules = level.getGameRules();
                rules.set(GameRules.ADVANCE_TIME, false, server);
                rules.set(GameRules.ADVANCE_WEATHER, false, server);
                rules.set(GameRules.SPAWN_MOBS, false, server);
                rules.set(GameRules.RANDOM_TICK_SPEED, 0, server);
                for (var cmd : new String[]{"time set 4000", "weather clear", "kill @e[type=!player]"})
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), cmd);
                var rng = new Random(620363);
                var leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
                for (int z = -6; z <= 78; z++) for (int x = -49; x <= 49; x++) {
                    var base = new BlockPos(x, 80, z);
                    boolean pond = (x-5)*(x-5)*2 + (z-11)*(z-11) < 75;
                    level.setBlock(base.below(), Blocks.STONE.defaultBlockState(), 18);
                    level.setBlock(base, (pond ? Blocks.WATER : Blocks.GRASS_BLOCK).defaultBlockState(), 18);
                    if (pond || z < 2) continue;
                    if (x >= -8 && x <= -3 && z >= 10 && z <= 11) {
                        for (int h = 1; h <= 5; h++) if (x == -8 || x == -3 || h >= 4)
                            level.setBlock(base.above(h), Blocks.STONE_BRICKS.defaultBlockState(), 18);
                    } else if ((x == -4 && z == 6) || (x == 10 && z == 9) || (z > 17 && x%5 == 0 && z%5 == 0 && rng.nextBoolean())) {
                        int height = 5 + rng.nextInt(4);
                        for (int h = 1; h <= height; h++) level.setBlock(base.above(h), Blocks.OAK_LOG.defaultBlockState(), 18);
                        for (int h = height-2; h <= height+1; h++)
                            for (int i=-2; i<=2; i++) for (int j=-2; j<=2; j++)
                                if ((i != 0 || j != 0 || h > height) && i*i+j*j <= (h < height ? 8 : 4))
                                    level.setBlock(base.offset(i,h,j), leaves, 18);
                    } else if (rng.nextInt(3) == 0 || (x == 0 && z == 3)) {
                        level.setBlock(base.above(), (rng.nextInt(8)==0 ? Blocks.POPPY : Blocks.SHORT_GRASS).defaultBlockState(), 18);
                    }
                }
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "tp @a 0.5 81 0.5 0 9");
            });
            ctx.waitFor(mc -> mc.player.getY() == 81 && shadersActive() == SHADERS, 1200);
            world.getConnection().waitForChunksRender(false, 1200);
            ctx.runOnClient(mc -> {
                clientThread = Thread.currentThread();
                mc.player.setYRot(0);
                mc.player.setXRot(9);
            });
            long warm = System.nanoTime();
            if (INDEPENDENT) freeRun(ctx, probe ? 3 : WARMUP);
            else ctx.waitFor(mc -> System.nanoTime() - warm > (probe ? 3L : WARMUP)*1_000_000_000, 10000);
            camera(ctx);
            for (int i = 0; i < 3; i++) {
                Files.move(ctx.takeScreenshot("anv-" + i), dir.resolve(i + ".png"), StandardCopyOption.REPLACE_EXISTING);
                ctx.waitTicks(9);
            }
            String latest = Files.readString(Path.of("logs/latest.log"));
            for (String proof : new String[]{SHADERS ? "Profile: " + Pattern.quote(System.getProperty("sodiumintel.anv_preset", "Custom")) + " " : "",
                    control ? "" : FabricLoader.getInstance().getModContainer("sodium_intel").orElseThrow()
                            .getMetadata().getVersion().getFriendlyString().equals("0.5.1-alpha.1")
                            ? "Active GPU: Intel.*branch=MESA_ANV" : "Driver configured=(?:AUTO|LINUX_ANV) .*effective=LINUX_ANV branch=MESA_ANV",
                    System.getProperty("sodiumintel.anv_proof", "(?!)")}) {
                if (!Pattern.compile(proof).matcher(latest).find()) throw new AssertionError("Missing activation " + proof);
            }
            if (probe) return;
            if (profile) {
                ctx.runOnClient(mc -> mc.player.connection.sendCommand("sodiumintel gpu start 90"));
                ctx.waitFor(mc -> dev.sodiumintel.GpuCapture.active(), 100);
                ctx.runOnClient(mc -> mc.player.connection.sendCommand("sodiumintel capture start 90"));
                ctx.waitFor(mc -> dev.sodiumintel.FrameCapture.isActive(), 100);
                ctx.runOnClient(mc -> {
                    if (!dev.sodiumintel.CpuAudit.ENABLED || (SHADERS && dev.sodiumintel.FrameCapture.irisFrame() == null)
                            || !dev.sodiumintel.GpuCapture.active()) throw new AssertionError("Missing profiler");
                    log.info("CpuAudit + IrisFrameProfiler + GpuCapture active");
                });
                if (!Files.readString(Path.of("logs/latest.log")).contains("IrisFrameProfiler + GpuCapture active"))
                    throw new AssertionError("Missing profile log");
            }
            try (var recording = startFlightRecorder()) {
                log.info("Verified latest.log, control={} warm={} ms START", control, (System.nanoTime()-warm)/1000000);
                ctx.runOnClient(mc -> {
                    FrameProbe.start(SECONDS);
                    if (UPDATES) changingBlocks = true;
                });
                if (INDEPENDENT) {
                    log.info("Independent client/server ticks");
                    freeRun(ctx, SECONDS + 1);
                    if (FrameProbe.recording()) throw new AssertionError("Incomplete sample");
                } else ctx.waitFor(mc -> !FrameProbe.recording(), 10000);
                if (recording != null) {
                    recording.stop();
                    recording.dump(dir.resolve("diagnostic.jfr"));
                }
            }
            FrameProbe.save(dir);
            if (!control && AnvBench.class.getClassLoader().getResource("dev/sodiumintel/PatrixCtmIndex.class") != null) {
                var metrics = dev.sodiumintel.PatrixCtmIndex.metrics();
                if (System.getProperty("sodiumintel.anv_patrix") == null && metrics.pairs() != 0)
                    throw new AssertionError("Indexed an unrelated pack");
                if (latest.contains("Patrix CTM indexed") && (metrics.pairs() == 0 || metrics.filteredRules() <= 0))
                    throw new AssertionError("CTM filtering did not run");
                Files.writeString(dir.resolve("ctm.csv"), "pairs,potential_rules,candidate_rules\n"
                        + metrics.pairs() + "," + metrics.potentialRules() + "," + metrics.candidateRules() + "\n");
            }
            if (UPDATES) {
                world.getServer().runOnServer(server -> {
                    if (batches != TARGET_BATCHES || changed != 8 * batches) throw new AssertionError("Missing block updates");
                    log.info("Terrain update ticks={} batches={} changes={}", serverTicks, batches, changed);
                });
                ctx.runOnClient(mc -> {
                    var expected = (TARGET_BATCHES & 1) != 0 ? Blocks.GLASS : Blocks.OAK_PLANKS;
                    for (int z = 23; z <= 39; z += 16) {
                        for (int x = -23; x <= 25; x += 16) {
                            if (!mc.level.getBlockState(new BlockPos(x, 84, z)).is(expected))
                                throw new AssertionError("Missing client update at " + x + "," + z);
                        }
                    }
                });
                Files.writeString(dir.resolve("updates.csv"), "ticks,batches,blocks\n" + serverTicks + "," + batches + "," + changed + "\n");
            }
            camera(ctx);
            if (System.getProperty("sodiumintel.anv_patrix") != null) {
                ctx.runOnClient(mc -> PatrixProbe.run(mc, dir));
            }
            if (profile) {
                ctx.runOnClient(mc -> mc.player.connection.sendCommand("sodiumintel gpu stop"));
                ctx.runOnClient(mc -> mc.player.connection.sendCommand("sodiumintel capture stop"));
                ctx.waitTicks(60);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
