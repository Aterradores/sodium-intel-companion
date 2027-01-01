package dev.sodiumintel.test.mixin;

import dev.sodiumintel.test.FrameProbe;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class BenchmarkClientMixin {
    @Inject(method = "run", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lcom/mojang/blaze3d/systems/RenderSystem;pollEvents(Lcom/mojang/blaze3d/platform/SDLEventHandler;)V"))
    private void afterPoll(CallbackInfo ci) { FrameProbe.polled(); }

    @Inject(method = "runTick", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/MouseHandler;handleAccumulatedMovement()V"))
    private void afterMovement(boolean tick, CallbackInfo ci) { FrameProbe.turned(); }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE",
            target = "Lcom/mojang/renderpearl/api/device/GpuSurface;acquireNextTexture()V"))
    private void beforeAcquire(boolean tick, CallbackInfo ci) { FrameProbe.acquiring(); }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lcom/mojang/renderpearl/api/device/GpuSurface;acquireNextTexture()V"))
    private void afterAcquire(boolean tick, CallbackInfo ci) { FrameProbe.acquired(); }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE",
            target = "Lcom/mojang/renderpearl/api/commands/CommandEncoder;submit()V"))
    private void beforeSubmit(boolean tick, CallbackInfo ci) { FrameProbe.submitting(); }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE",
            target = "Lcom/mojang/renderpearl/api/device/GpuSurface;present()V"))
    private void beforePresent(boolean tick, CallbackInfo ci) { FrameProbe.presenting(); }

    @Inject(method = "renderFrame", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lcom/mojang/renderpearl/api/device/GpuSurface;present()V"))
    private void afterPresent(boolean tick, CallbackInfo ci) { FrameProbe.presented(); }
}
