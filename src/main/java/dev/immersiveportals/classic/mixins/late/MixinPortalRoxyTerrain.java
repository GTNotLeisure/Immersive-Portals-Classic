package dev.immersiveportals.classic.mixins.late;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import cpw.mods.fml.common.gameevent.TickEvent;
import dev.immersiveportals.classic.compat.roxy.RoxyLodSource;
import dev.immersiveportals.classic.compat.roxy.RoxyResourceHandoff;
import dev.immersiveportals.classic.compat.roxy.RoxyWorldPreparation.CaptureWindow;

@Pseudo
@Mixin(targets = "net.rasanovum.roxy.legacy.terrain.ModernTerrain", remap = false)
public abstract class MixinPortalRoxyTerrain implements RoxyLodSource.Terrain {

    @Shadow
    private WorldClient world;

    @Shadow
    private Object runtime;

    @Shadow
    private long captureTimeThisFrame;

    @Unique
    private final CaptureWindow ipclassic$captureWindow = new CaptureWindow();

    @Invoker("start")
    protected abstract void ipclassic$start() throws Exception;

    @Invoker("fail")
    protected abstract void ipclassic$fail(Throwable error);

    @Inject(
        method = "tick",
        at = @At(value = "INVOKE", target = "Lnet/rasanovum/roxy/legacy/terrain/ModernTerrain;start()V", ordinal = 0),
        cancellable = true,
        require = 0)
    private void ipclassic$presentArrival(TickEvent.ClientTickEvent event, CallbackInfo ci) {
        if (RoxyResourceHandoff.deferStart()) ci.cancel();
    }

    @Inject(method = "renderTick", at = @At("RETURN"), require = 0)
    private void ipclassic$startAfterArrival(TickEvent.RenderTickEvent event, CallbackInfo ci) {
        if (event.phase != TickEvent.Phase.START) return;
        ipclassic$captureWindow.rendered();
        if (!RoxyResourceHandoff.resumeStart()) return;
        var client = Minecraft.getMinecraft();
        try {
            if (runtime == null && isEnabled() && client.thePlayer != null && !client.isGamePaused()) ipclassic$start();
        } catch (Exception | LinkageError failure) {
            ipclassic$fail(failure);
        } finally {
            RoxyResourceHandoff.finish();
        }
    }

    @Inject(method = "stop(Z)V", at = @At("HEAD"), require = 0)
    private void ipclassic$cancelStart(boolean preserveObservations, CallbackInfo ci) {
        ipclassic$captureWindow.reset();
        RoxyResourceHandoff.cancelStart();
    }

    @Inject(
        method = "tick",
        at = @At(value = "INVOKE", target = "Lnet/rasanovum/roxy/legacy/terrain/ModernTerrain;captureUntil(J)V"),
        require = 0)
    private void ipclassic$clientTickCapture(TickEvent.ClientTickEvent event, CallbackInfo ci) {
        ipclassic$captureWindow.tick();
    }

    @ModifyVariable(method = "captureUntil(J)V", at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
    private long ipclassic$captureDeadline(long deadline) {
        return ipclassic$captureWindow.deadline(deadline, captureTimeThisFrame);
    }

    @Inject(method = "captureUntil(J)V", at = @At("RETURN"), require = 0)
    private void ipclassic$captureComplete(long deadline, CallbackInfo ci) {
        ipclassic$captureWindow.captured();
    }

    @Override
    public WorldClient ipclassic$clientWorld() {
        return world;
    }

    @Override
    public Object ipclassic$runtime() {
        return runtime;
    }

    @Inject(method = "initialize()V", at = @At("RETURN"), require = 0)
    private void ipclassic$registerTerrain(CallbackInfo ci) {
        RoxyLodSource.register(this);
    }
}
