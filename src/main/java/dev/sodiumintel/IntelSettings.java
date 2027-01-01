package dev.sodiumintel;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentSkipListSet;

/** The loader can read this class before Minecraft, Sodium or RenderSystem exist. */
public final class IntelSettings {
    public enum Mode { AUTO, WINDOWS_WDDM, LINUX_ANV }
    public enum Choice { INHERIT, ON, OFF }

    private static final String PACING = "stagingAwareScheduling";
    private static final String WORKERS = "integratedWorkerHeadroom";
    private static final String MODE = "driverProfile";

    private IntelSettings() {}

    // Freeze structural choices before transformation. Video options only edit the next launch.
    private static final class Session {
        static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("sodium-intel.properties");
        static final Values INITIAL = load(PATH);
        static final DriverPlan STARTUP = DriverPlan.startup(INITIAL, System.getProperty("os.name", ""));
        static final Set<String> OMITTED = new ConcurrentSkipListSet<>();
        static volatile Values current = INITIAL;
    }

    public static DriverPlan startup() { return Session.STARTUP; }
    public static void omitted(String name) { Session.OMITTED.add(name); }
    static Set<String> omittedMixins() { return Session.OMITTED; }
    static Values initial() { return Session.INITIAL; }
    static Values values() { return Session.current; }

    static void setMode(Mode mode) {
        var v = values();
        Session.current = new Values(v.pacing(), v.workerHeadroom(), mode, v.overrides());
    }

    static void setChoice(DriverPlan.Feature feature, Choice choice) {
        Session.current = values().withChoice(feature, choice);
    }

    static void setPacing(boolean pacing) {
        var v = values();
        Session.current = new Values(pacing, v.workerHeadroom(), v.mode(), v.overrides());
    }

    static void setWorkerHeadroom(boolean workers) {
        var v = values();
        Session.current = new Values(v.pacing(), workers, v.mode(), v.overrides());
    }

    static Values load(Path path) {
        var properties = new Properties();
        if (Files.isRegularFile(path)) {
            try (var reader = Files.newBufferedReader(path)) {
                properties.load(reader);
            } catch (IOException | IllegalArgumentException error) {
                LoggerFactory.getLogger("Sodium Intel Companion").warn("Could not read {}", path, error);
                properties.clear();
            }
        }
        Mode mode;
        try {
            mode = Mode.valueOf(properties.getProperty(MODE, "AUTO").strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            mode = Mode.AUTO;
        }
        var overrides = new EnumMap<DriverPlan.Feature, Boolean>(DriverPlan.Feature.class);
        for (var feature : DriverPlan.Feature.values()) {
            Boolean value = booleanProperty(properties, feature.key(), null);
            if (feature == DriverPlan.Feature.FACE_CULLING_CACHE && !properties.containsKey(feature.key())) {
                value = booleanProperty(properties, "override.FACE_CACHE", null);
            }
            if (value != null) overrides.put(feature, value);
        }
        return new Values(booleanProperty(properties, PACING, true), booleanProperty(properties, WORKERS, false),
                mode, overrides);
    }

    private static Boolean booleanProperty(Properties properties, String key, Boolean fallback) {
        String raw = properties.getProperty(key, "").strip();
        if ("true".equalsIgnoreCase(raw)) return true;
        if ("false".equalsIgnoreCase(raw)) return false;
        return fallback;
    }

    static void save() {
        try {
            save(Session.PATH, values());
        } catch (IOException error) {
            IntelCompanion.LOGGER.error("Could not save {}", Session.PATH, error);
        }
    }

    static void save(Path path, Values values) throws IOException {
        var properties = new Properties();
        properties.setProperty(MODE, values.mode().name());
        properties.setProperty(PACING, Boolean.toString(values.pacing()));
        properties.setProperty(WORKERS, Boolean.toString(values.workerHeadroom()));
        values.overrides().forEach((flag, value) -> properties.setProperty(flag.key(), value.toString()));
        Path dir = path.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        Path temp = Files.createTempFile(dir, "sodium-intel-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temp)) {
                properties.store(writer, "Sodium Intel Companion");
            }
            try {
                Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException error) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    record Values(boolean pacing, boolean workerHeadroom, Mode mode, Map<DriverPlan.Feature, Boolean> overrides) {
        Values { overrides = Map.copyOf(overrides); }

        Choice choice(DriverPlan.Feature feature) {
            Boolean override = overrides.get(feature);
            return override == null ? Choice.INHERIT : override ? Choice.ON : Choice.OFF;
        }

        Values withChoice(DriverPlan.Feature feature, Choice choice) {
            var copy = new EnumMap<DriverPlan.Feature, Boolean>(DriverPlan.Feature.class);
            copy.putAll(overrides);
            if (choice == Choice.INHERIT) copy.remove(feature);
            else copy.put(feature, choice == Choice.ON);
            return new Values(pacing, workerHeadroom, mode, copy);
        }
    }
}
