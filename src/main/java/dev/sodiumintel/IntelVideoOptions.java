package dev.sodiumintel;

import net.caffeinemc.mods.sodium.api.config.ConfigEntryPoint;
import net.caffeinemc.mods.sodium.api.config.option.OptionFlag;
import net.caffeinemc.mods.sodium.api.config.structure.ConfigBuilder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

public final class IntelVideoOptions implements ConfigEntryPoint {
    @Override
    public void registerConfigLate(ConfigBuilder builder) {
        builder.registerOwnModOptions()
                .addPage(builder.createOptionPage()
                        .setName(Component.translatable("sodium_intel.options.page"))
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
                                .setFlags(OptionFlag.REQUIRES_RENDERER_RELOAD)));
    }
}
