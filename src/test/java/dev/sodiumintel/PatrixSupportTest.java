package dev.sodiumintel;

import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.ResourceManager;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class PatrixSupportTest {
    private static final String[] SIGNALS = {"optifine/cem/allay.jem", "optifine/random/entity/cow/cow.properties",
            "optifine/ctm/a/0_n.png", "optifine/ctm/a/0_s.png"};

    @Test
    void compatibleSignatureRequiresTheWholeSet() {
        for (int mask = 0; mask <= 15; mask++) {
            var signature = new PatrixSupport.Signature();
            for (int i = 0; i < 4; i++) if ((mask & (1 << i)) != 0) signature.observe(SIGNALS[i]);
            assertEquals(mask == 15, signature.matches());
        }
    }

    private static ResourceManager manager() {
        return (ResourceManager) Proxy.newProxyInstance(ResourceManager.class.getClassLoader(),
                new Class<?>[]{ResourceManager.class}, (self, method, args) -> { throw new AssertionError(); });
    }

    private static PackResources pack(String name, AtomicInteger scans, String... paths) {
        return (PackResources) Proxy.newProxyInstance(PackResources.class.getClassLoader(),
                new Class<?>[]{PackResources.class}, (self, method, args) -> switch (method.getName()) {
                    case "packId" -> name;
                    case "listResources" -> {
                        scans.incrementAndGet();
                        for (String path : paths) ((PackResources.ResourceOutput) args[3])
                                .accept(Identifier.withDefaultNamespace(path), null);
                        yield null;
                    }
                    default -> throw new AssertionError();
                });
    }

    @Test
    void neitherFileNameNorOtherActivePacksGrantEligibility() {
        var scans = new AtomicInteger();
        var first = manager();
        var normal = Identifier.withDefaultNamespace("optifine/ctm/a/stairs.properties");
        var patrix = Identifier.withDefaultNamespace("optifine/ctm/patrix/a/stairs.properties");
        var unrelated = pack("file/Patrix.zip", scans);
        var similar = pack("file/renamed.zip", scans, SIGNALS);
        assertTrue(PatrixSupport.eligible(first, unrelated, patrix));
        assertFalse(PatrixSupport.eligible(first, pack("vanilla", scans), patrix));
        assertFalse(PatrixSupport.eligible(first, similar, Identifier.parse("other:" + patrix.getPath())));
        assertEquals(0, scans.get());
        assertTrue(PatrixSupport.eligible(first, similar, normal));
        assertTrue(PatrixSupport.eligible(first, similar, normal));
        assertEquals(1, scans.get());
        assertTrue(PatrixSupport.eligible(manager(), similar, normal));
        assertEquals(2, scans.get());
        assertFalse(PatrixSupport.eligible(first, unrelated, normal));
        assertFalse(PatrixSupport.acceptsCtm(new Object()));
    }
}
