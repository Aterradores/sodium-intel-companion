package dev.sodiumintel.runtime;

import com.google.gson.JsonParser;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OptionalSpiPackagingTest {
    private static final String BRIDGE = "dev.sodiumintel.runtime.RuntimePressureBridge";
    private static final Path JAR = Path.of(System.getProperty("sodiumintel.testJar"));

    @Test
    void onlyTheCustomEntrypointMayLinkTheApi() throws Exception {
        String bridgePath = BRIDGE.replace('.', '/');
        try (var zip = new ZipFile(JAR.toFile())) {
            var json = new String(zip.getInputStream(zip.getEntry("fabric.mod.json")).readAllBytes(), StandardCharsets.UTF_8);
            var mod = JsonParser.parseString(json).getAsJsonObject();
            assertFalse(mod.getAsJsonObject("depends").has("java_runtime_companion"));
            assertEquals(BRIDGE, mod.getAsJsonObject("entrypoints").getAsJsonArray("java-runtime-companion:spi")
                    .get(0).getAsString());
            assertNotNull(zip.getEntry(bridgePath + ".class"));
            for (var entries = zip.entries(); entries.hasMoreElements();) {
                var entry = entries.nextElement();
                String name = entry.getName();
                assertFalse(name.startsWith("dev/javaruntime/")
                        || (name.endsWith(".jar") && name.contains("java-runtime-companion")), name);
                if (!name.endsWith(".class") || name.equals(bridgePath + ".class")) continue;
                var bytes = new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.ISO_8859_1);
                assertFalse(bytes.contains("dev/javaruntime/") || bytes.contains(bridgePath), name);
            }
        }
    }

    @Test
    void loadsTheRealBudgetWithOnlyTheModJarAndJdk() throws Exception {
        try (var loader = new URLClassLoader(new URL[]{JAR.toUri().toURL()}, ClassLoader.getPlatformClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (name.startsWith("dev.javaruntime.") || name.equals(BRIDGE)) fail("Eager SPI link: " + name);
                return super.loadClass(name, resolve);
            }
        }) {
            var type = loader.loadClass("dev.sodiumintel.runtime.FrameBudget");
            var budget = type.getField("CLIENT").get(null);
            type.getMethod("beginFrame").invoke(budget);
            var due = type.getMethod("refreshDue", long.class, long.class);
            assertEquals(false, due.invoke(budget, 2_000_000_000L, 1L));
            assertEquals(true, due.invoke(budget, 2_000_000_001L, 1L));
        }
    }
}
