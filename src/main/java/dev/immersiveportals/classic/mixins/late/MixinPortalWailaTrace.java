package dev.immersiveportals.classic.mixins.late;

import java.util.ArrayList;

import net.minecraft.entity.Entity;
import net.minecraft.item.ItemStack;
import net.minecraft.util.MovingObjectPosition;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.client.PortalInspection;
import dev.immersiveportals.classic.client.PortalTargeting;
import dev.immersiveportals.classic.compat.PortalWaila;
import mcp.mobius.waila.overlay.RayTracing;

@Mixin(value = RayTracing.class, remap = false)
public abstract class MixinPortalWailaTrace {

    @Shadow
    private MovingObjectPosition target;

    @Inject(method = "clear", at = @At("HEAD"))
    private void ipclassic$clear(CallbackInfo callback) {
        PortalWaila.clear();
        if (!PortalTargeting.intercepts()) PortalInspection.dismiss();
    }

    @Inject(method = "getTarget", at = @At("HEAD"), cancellable = true)
    private void ipclassic$current(CallbackInfoReturnable<MovingObjectPosition> callback) {
        if (PortalWaila.remote(target) && !PortalWaila.current()) callback.setReturnValue(null);
    }

    @Inject(method = "fire", at = @At("HEAD"), cancellable = true)
    private void ipclassic$trace(CallbackInfo callback) {
        PortalWaila.clear();
        if (!PortalTargeting.intercepts()) {
            PortalInspection.dismiss();
            return;
        }
        target = PortalWaila.trace();
        callback.cancel();
    }

    @Inject(method = "getIdentifierEntity", at = @At("HEAD"), cancellable = true)
    private void ipclassic$entity(CallbackInfoReturnable<Entity> callback) {
        if (PortalWaila.remote(target)) callback.setReturnValue(PortalWaila.current() ? PortalWaila.entity() : null);
    }

    @Inject(method = "getIdentifierItems", at = @At("HEAD"), cancellable = true)
    private void ipclassic$items(CallbackInfoReturnable<ArrayList<ItemStack>> callback) {
        if (!PortalWaila.remote(target)) return;
        var items = new ArrayList<ItemStack>(1);
        var item = PortalWaila.current() ? PortalWaila.stack() : null;
        if (item != null) items.add(item);
        callback.setReturnValue(items);
    }
}
