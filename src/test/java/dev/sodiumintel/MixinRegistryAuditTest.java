package dev.sodiumintel;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Verifies every mixin listed in {@code sodium-intel.mixins.json} exists as a compiled class and
 * every {@code @Mixin} class under {@code src/main/java/dev/sodiumintel/mixin} is registered.
 */
class MixinRegistryAuditTest {
    @Test
    void allRegisteredMixinsExistAndNoMixinIsUnregistered() throws IOException {
        String json;
        try (var stream = getClass().getResourceAsStream("/sodium-intel.mixins.json")) {
            assertNotNull(stream, "sodium-intel.mixins.json missing from classpath");
            json = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }

        int clientStart = json.indexOf("\"client\"");
        int arrayStart = json.indexOf('[', clientStart);
        int arrayEnd = json.indexOf(']', arrayStart);
        assertTrue(clientStart >= 0 && arrayStart > clientStart && arrayEnd > arrayStart);
        String clientBlock = json.substring(arrayStart, arrayEnd);

        Set<String> registered = new HashSet<>();
        Matcher entryMatcher = Pattern.compile("\"([A-Za-z0-9_$.]+)\"").matcher(clientBlock);
        while (entryMatcher.find()) {
            String name = entryMatcher.group(1);
            assertTrue(registered.add(name), "Duplicate mixin entry: " + name);
            String resource = "/dev/sodiumintel/mixin/" + name.replace('.', '/') + ".class";
            assertNotNull(getClass().getResource(resource), "Registered mixin missing compiled class: " + name);
        }
        assertFalse(registered.isEmpty());

        Path mixinDir = Path.of("src/main/java/dev/sodiumintel/mixin");
        if (Files.isDirectory(mixinDir)) {
            try (var files = Files.list(mixinDir)) {
                for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                    String content = Files.readString(file, StandardCharsets.UTF_8);
                    if (content.contains("@Mixin(")) {
                        String simpleName = file.getFileName().toString().replace(".java", "");
                        assertTrue(registered.contains(simpleName),
                                "Compiled @Mixin class is not registered in sodium-intel.mixins.json: " + simpleName);
                    }
                }
            }
        }
    }
}
