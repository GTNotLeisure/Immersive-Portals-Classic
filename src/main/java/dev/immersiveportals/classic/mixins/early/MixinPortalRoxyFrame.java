package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import cpw.mods.fml.common.gameevent.TickEvent;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.render.DimensionPreparation;
import dev.immersiveportals.classic.client.render.PortalRenderer;
import dev.immersiveportals.classic.client.render.PortalShaderView;
import dev.immersiveportals.classic.compat.roxy.RoxyComputeStages;
import dev.immersiveportals.classic.compat.roxy.RoxyHierarchy;
import dev.immersiveportals.classic.compat.roxy.RoxyModelCache;
import dev.immersiveportals.classic.compat.roxy.RoxyPortalDepth;
import dev.immersiveportals.classic.compat.roxy.RoxyResourceHandoff;
import dev.immersiveportals.classic.compat.roxy.RoxyShaderWarmup;
import dev.immersiveportals.classic.compat.roxy.RoxyWorldPreparation;

@Pseudo
@Mixin(targets = "net.rasanovum.roxy.legacy.terrain.ModernTerrain", remap = false)
public abstract class MixinPortalRoxyFrame {

    @Inject(method = "beforeWorldEffects(F)V", at = @At("RETURN"), require = 0)
    private static void ipclassic$afterNativeTerrain(float partialTicks, CallbackInfo ci) {
        PortalRenderer.afterDistantTerrain();
    }

    @Inject(method = "renderTick", at = @At("RETURN"), require = 0)
    private void ipclassic$preparePrograms(TickEvent.RenderTickEvent event, CallbackInfo ci) {
        var world = Minecraft.getMinecraft().theWorld;
        if (event.phase == TickEvent.Phase.START) {
            RoxyPortalDepth.markPrimaryFrame(world);
            return;
        }
        boolean landing = RoxyPortalDepth.firstPrimaryFrame(world);
        RoxyPortalDepth.markPrimaryFrame(null);
        RoxyResourceHandoff.submitDownloads();
        if (!landing) RoxyComputeStages.prepareFrame();
    }

    @Inject(method = "prepareShaderFrame()V", at = @At("HEAD"), cancellable = true, require = 0)
    private static void ipclassic$keepMainViewport(CallbackInfo ci) {
        if (PortalShaderView.rendering()) ci.cancel();
        else RoxyShaderWarmup.tick();
    }

    @Inject(method = "start()V", at = @At("RETURN"), require = 0)
    private void ipclassic$modelsReady(CallbackInfo ci) {
        RoxyModelCache.started();
        DimensionPreparation.terrainStarted(Minecraft.getMinecraft());
    }

    @Inject(method = "stop(Z)V", at = @At("HEAD"), require = 0)
    private void ipclassic$releasePortalDepth(boolean preserveObservations, CallbackInfo ci) {
        RoxyHierarchy.beginFrame();
        boolean reset = preserveObservations || !PortalHandoff.changingDimension();
        RoxyShaderWarmup.stop(reset);
        if (preserveObservations) RoxyModelCache.clear();
        else if (reset) RoxyModelCache.detach();
        else RoxyWorldPreparation.departing();
        RoxyPortalDepth.release();
    }
}
