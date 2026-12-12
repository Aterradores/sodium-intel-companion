package dev.sodiumintel;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

final class IntelSettings {
    private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("sodium-intel.properties");
    private static final String PACING = "stagingAwareScheduling";
    private static final String WORKERS = "integratedWorkerHeadroom";
    private static Values values = load();

    private IntelSettings() {
    }

    static Values values() {
        return values;
    }

    static void setPacing(boolean pacing) {
        values = new Values(pacing, values.workerHeadroom());
    }

    static void setWorkerHeadroom(boolean workerHeadroom) {
        values = new Values(values.pacing(), workerHeadroom);
    }

    private static Values load() {
        var properties = new Properties();
        if (Files.isRegularFile(PATH)) {
            try (var reader = Files.newBufferedReader(PATH)) {
                properties.load(reader);
            } catch (IOException | IllegalArgumentException error) {
                IntelCompanion.LOGGER.warn("Could not read {}", PATH, error);
                properties.clear();
            }
        }
        return new Values(booleanProperty(properties, PACING, true), booleanProperty(properties, WORKERS, false));
    }

    private static boolean booleanProperty(Properties properties, String key, boolean defaultValue) {
        String raw = properties.getProperty(key, "");
        if ("true".equalsIgnoreCase(raw)) return true;
        if ("false".equalsIgnoreCase(raw)) return false;
        return defaultValue;
    }

    static void save() {
        var properties = new Properties();
        properties.setProperty(PACING, Boolean.toString(values.pacing()));
        properties.setProperty(WORKERS, Boolean.toString(values.workerHeadroom()));
        try {
            Files.createDirectories(PATH.getParent());
            Path temp = Files.createTempFile(PATH.getParent(), "sodium-intel-", ".tmp");
            try {
                try (var writer = Files.newBufferedWriter(temp)) {
                    properties.store(writer, "Sodium Intel Companion");
                }
                try {
                    Files.move(temp, PATH, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException error) {
                    Files.move(temp, PATH, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException error) {
            IntelCompanion.LOGGER.error("Could not save {}", PATH, error);
        }
    }

    record Values(boolean pacing, boolean workerHeadroom) {
    }
}
