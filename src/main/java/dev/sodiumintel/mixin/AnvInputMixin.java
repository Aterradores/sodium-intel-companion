package dev.sodiumintel.mixin;

import dev.sodiumintel.AnvFramePacer;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class AnvInputMixin {
    @Inject(method = "run", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/systems/RenderSystem;pollEvents(Lcom/mojang/blaze3d/platform/SDLEventHandler;)V"))
    private void sodiumIntel$beforeInput(CallbackInfo ci) {
        AnvFramePacer.beforeEvents((Minecraft) (Object) this);
    }
}
