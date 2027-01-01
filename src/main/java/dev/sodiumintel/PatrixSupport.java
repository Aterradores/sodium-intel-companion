package dev.sodiumintel;

import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;

import java.lang.ref.WeakReference;

/** Provenance is attached to each loaded rule. Never infer eligibility from a zip's filename. */
public final class PatrixSupport {
    public interface Origin {
        boolean sodiumIntel$eligiblePack();
    }

    private PatrixSupport() {}

    public static boolean acceptsCtm(Object properties) {
        return properties instanceof Origin origin && origin.sodiumIntel$eligiblePack();
    }

    // Continuity reads each pack sequentially. Memoize at most the last scan, scoped to
    // a particular reload and pack object. Never retain a closed zip or a previous world.
    private static WeakReference<ResourceManager> lastManager = new WeakReference<>(null);
    private static WeakReference<PackResources> lastPack = new WeakReference<>(null);
    private static boolean compatible;

    public static boolean eligible(ResourceManager manager, PackResources pack, Identifier rule) {
        if (manager == null || pack == null || rule == null || !"minecraft".equals(rule.getNamespace())
                || !pack.packId().startsWith("file/")) return false;
        String path = rule.getPath();
        if (!path.startsWith("optifine/ctm/") || !path.endsWith(".properties")) return false;
        // Basic and its optional overlay packs use this directory, even when renamed.
        if (path.startsWith("optifine/ctm/patrix/")) return true;
        return similar(manager, pack);
    }

    private static synchronized boolean similar(ResourceManager manager, PackResources pack) {
        if (lastManager.get() == manager && lastPack.get() == pack) return compatible;
        var signature = new Signature();
        boolean complete = false;
        try {
            pack.listResources(PackType.CLIENT_RESOURCES, "minecraft", "optifine",
                    (id, data) -> signature.observe(id.getPath()));
            complete = signature.matches();
        } catch (RuntimeException ignored) {
            // A custom pack may only support Continuity's narrower directory query.
        }
        lastManager = new WeakReference<>(manager);
        lastPack = new WeakReference<>(pack);
        return compatible = complete;
    }

    /** All signals must occur in this one pack, never in a merged resource stack. */
    static final class Signature {
        private boolean model, random, normal, specular;

        void observe(String path) {
            if (path.startsWith("optifine/cem/") && path.endsWith(".jem")) model = true;
            if (path.startsWith("optifine/random/entity/") && path.endsWith(".properties")) random = true;
            if (path.startsWith("optifine/ctm/")) {
                if (path.endsWith("_n.png")) normal = true;
                if (path.endsWith("_s.png")) specular = true;
            }
        }

        boolean matches() { return model && random && normal && specular; }
    }
}
