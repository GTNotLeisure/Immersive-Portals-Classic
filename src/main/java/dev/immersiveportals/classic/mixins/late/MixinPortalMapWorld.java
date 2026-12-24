package dev.immersiveportals.classic.mixins.late;

import net.minecraftforge.event.world.WorldEvent;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.compat.PortalMapView;
import journeymap.client.forge.event.WorldEventHandler;

@Mixin(value = WorldEventHandler.class, remap = false)
public abstract class MixinPortalMapWorld {

    @Inject(method = "invoke", at = @At("HEAD"), cancellable = true)
    private void ipclassic$keepDestination(WorldEvent.Unload event, CallbackInfo callback) {
        if (PortalMapView.leavingOtherWorld(event.world)) callback.cancel();
    }
}
