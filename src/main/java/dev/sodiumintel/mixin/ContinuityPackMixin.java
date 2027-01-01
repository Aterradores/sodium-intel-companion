package dev.sodiumintel.mixin;

import dev.sodiumintel.PatrixSupport;
import me.pepperbell.continuity.client.properties.BaseCtmProperties;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.ResourceManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Properties;

@Pseudo
@Mixin(value = BaseCtmProperties.class, remap = false)
abstract class ContinuityPackMixin implements PatrixSupport.Origin {
    @Unique private boolean sodiumIntel$eligible;

    @Inject(method = "<init>", at = @At("RETURN"), require = 0)
    private void sodiumIntel$recordOrigin(Properties properties, Identifier id, PackResources pack, int priority,
                                          ResourceManager manager, String method, CallbackInfo ci) {
        sodiumIntel$eligible = PatrixSupport.eligible(manager, pack, id);
    }

    @Override
    public boolean sodiumIntel$eligiblePack() { return sodiumIntel$eligible; }
}
