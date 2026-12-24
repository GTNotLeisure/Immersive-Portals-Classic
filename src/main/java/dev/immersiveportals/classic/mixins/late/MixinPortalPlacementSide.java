package dev.immersiveportals.classic.mixins.late;

import net.minecraftforge.event.world.BlockEvent.PlaceEvent;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.server.PortalPlacement;
import ganymedes01.etfuturum.core.handlers.ServerEventHandler;

@Mixin(value = ServerEventHandler.class, remap = false)
public abstract class MixinPortalPlacementSide {

    @ModifyExpressionValue(
        method = "onPlaceBlock",
        at = @At(value = "INVOKE", target = "Ljava/lang/ThreadLocal;get()Ljava/lang/Object;"))
    private Object ipclassic$placementFace(Object lastHit, PlaceEvent event) {
        return event.blockSnapshot instanceof PortalPlacement placement ? placement.side()
            .ordinal() : lastHit;
    }
}
