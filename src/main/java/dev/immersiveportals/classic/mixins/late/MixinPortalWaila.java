package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import cpw.mods.fml.common.gameevent.TickEvent;
import dev.immersiveportals.classic.client.PortalTargeting;
import dev.immersiveportals.classic.compat.PortalWaila;
import mcp.mobius.waila.overlay.RayTracing;
import mcp.mobius.waila.overlay.Tooltip;
import mcp.mobius.waila.overlay.WailaTickHandler;

@Mixin(value = WailaTickHandler.class, remap = false)
public abstract class MixinPortalWaila {

    @Shadow
    private static Tooltip tooltip;

    @Inject(
        method = "tickClient",
        at = @At(value = "INVOKE", target = "Lmcp/mobius/waila/overlay/RayTracing;fire()V", shift = At.Shift.AFTER),
        cancellable = true)
    private void ipclassic$remoteTooltip(TickEvent.ClientTickEvent event, CallbackInfo callback) {
        var target = RayTracing.instance()
            .getTarget();
        if (target == null && PortalTargeting.intercepts()) tooltip = null;
        else if (PortalWaila.remote(target)) tooltip = PortalWaila.tooltip();
        else return;
        callback.cancel();
    }
}
