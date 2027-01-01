package dev.sodiumintel;

import net.caffeinemc.mods.sodium.api.config.ConfigEntryPoint;
import net.caffeinemc.mods.sodium.api.config.option.OptionFlag;
import net.caffeinemc.mods.sodium.api.config.structure.ConfigBuilder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import java.util.List;
import java.util.Locale;

import static dev.sodiumintel.DriverPlan.Feature.*;

public final class IntelVideoOptions implements ConfigEntryPoint {
    @Override
    public void registerConfigLate(ConfigBuilder builder) {
        var experiments = builder.createOptionGroup()
                .setName(Component.translatable("sodium_intel.options.experiments"));
        for (var feature : List.of(ANV_INPUT_PACING, ANV_GPU_ECO, ANV_PATRIX_CTM, ANV_GEOMETRY,
                ANV_ASYNC_CULLING, ANV_SODIUM_TERRAIN, ANV_TERRAIN, ANV_SUN_RAYS, ANV_BLOOM, ANV_DBAO, ANV_CLOUDS,
                MAKEUP_LIGHT_WIND, WIND_PAUSE, SHADOW_PASS, CUTOUT_PREPASS, COMPOSITE_ELISION,
                FACE_CULLING_CACHE, COMPACT_FOREST, MESH_MEMORY)) {
            String id = feature.name().toLowerCase(Locale.ROOT);
            String key = "sodium_intel.options." + id;
            experiments.addOption(builder.createEnumOption(Identifier.fromNamespaceAndPath(IntelCompanion.ID, id),
                            IntelSettings.Choice.class)
                    .setName(Component.translatable(key))
                    .setTooltip(Component.translatable(key + ".tooltip")
                            .append(" ").append(Component.translatable("sodium_intel.options.restart")))
                    .setElementNameProvider(choice -> Component.translatable("sodium_intel.options.choice."
                            + choice.name().toLowerCase(Locale.ROOT)))
                    .setStorageHandler(IntelSettings::save)
                    .setBinding(value -> IntelSettings.setChoice(feature, value), () -> IntelSettings.values().choice(feature))
                    .setDefaultValue(IntelSettings.Choice.INHERIT)
                    .setFlags(OptionFlag.REQUIRES_GAME_RESTART));
        }
        builder.registerOwnModOptions()
                .addPage(builder.createOptionPage()
                        .setName(Component.translatable("sodium_intel.options.page"))
                        .addOption(builder.createEnumOption(Identifier.fromNamespaceAndPath(IntelCompanion.ID, "driver_profile"),
                                        IntelSettings.Mode.class)
                                .setName(Component.translatable("sodium_intel.options.profile"))
                                .setTooltip(Component.translatable("sodium_intel.options.profile.tooltip"))
                                .setElementNameProvider(mode -> Component.translatable("sodium_intel.options.profile."
                                        + mode.name().toLowerCase(Locale.ROOT)))
                                .setStorageHandler(IntelSettings::save)
                                .setBinding(IntelSettings::setMode, () -> IntelSettings.values().mode())
                                .setDefaultValue(IntelSettings.Mode.AUTO)
                                .setFlags(OptionFlag.REQUIRES_GAME_RESTART))
                        .addOption(builder.createBooleanOption(Identifier.fromNamespaceAndPath(IntelCompanion.ID, "pacing"))
                                .setName(Component.translatable("sodium_intel.options.pacing"))
                                .setTooltip(Component.translatable("sodium_intel.options.pacing.tooltip"))
                                .setStorageHandler(IntelSettings::save)
                                .setBinding(IntelSettings::setPacing, () -> IntelSettings.values().pacing())
                                .setDefaultValue(true)
                                .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD))
                        .addOption(builder.createBooleanOption(Identifier.fromNamespaceAndPath(IntelCompanion.ID, "worker_headroom"))
                                .setName(Component.translatable("sodium_intel.options.worker_headroom"))
                                .setTooltip(Component.translatable("sodium_intel.options.worker_headroom.tooltip"))
                                .setStorageHandler(IntelSettings::save)
                                .setBinding(IntelSettings::setWorkerHeadroom, () -> IntelSettings.values().workerHeadroom())
                                .setDefaultValue(false)
                                .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD))
                        .addOptionGroup(experiments));
    }
}
