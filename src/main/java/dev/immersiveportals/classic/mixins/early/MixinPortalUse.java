package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.api.PortalItemUse.Mode;
import dev.immersiveportals.classic.api.client.PortalTargets;
import dev.immersiveportals.classic.client.PortalTargeting;
import dev.immersiveportals.classic.frameless.DoorTool;
import dev.immersiveportals.classic.item.CommandStick;
import dev.immersiveportals.classic.net.UseMessage.Action;
import dev.immersiveportals.classic.portal.PortalRay;

@Mixin(Minecraft.class)
public abstract class MixinPortalUse {

    @Shadow
    private int rightClickDelayTimer;

    @Shadow
    private int leftClickCounter;

    private static boolean ipclassic$displayCallback(CallbackInfo callback) {
        if (PortalTargets.current(Minecraft.getMinecraft().thePlayer) == null) return false;
        /*
         * A provider can invoke a key handler while reading the temporary destination hit.
         */
        callback.cancel();
        return true;
    }

    @Inject(method = "func_147121_ag", at = @At("HEAD"), cancellable = true)
    private void ipclassic$use(CallbackInfo callback) {
        if (ipclassic$displayCallback(callback)) return;
        var client = Minecraft.getMinecraft();
        var player = client.thePlayer;
        var tool = DoorTool.held(player);
        var held = player.getHeldItem();
        if (tool != null || held != null && held.getItem() instanceof CommandStick) {
            if (client.objectMouseOver != null && client.objectMouseOver.entityHit != null) {
                rightClickDelayTimer = 4;
                if (tool != null) tool.onItemRightClick(held, player.worldObj, player);
                else client.playerController.sendUseItem(player, player.worldObj, held);
                callback.cancel();
            }
            return;
        }
        if (!PortalTargeting.intercepts() || !PortalTargeting.hasTarget()) return;
        var mode = PortalRay.itemMode(player);
        if (mode == Mode.PLAYER && !PortalTargeting.storage() && !PortalTargeting.feeding()) return;
        rightClickDelayTimer = 4;
        if (mode != Mode.DISABLED) PortalTargeting.click(Action.USE);
        callback.cancel();
    }

    @Inject(method = "func_147112_ai", at = @At("HEAD"), cancellable = true)
    private void ipclassic$pick(CallbackInfo callback) {
        if (ipclassic$displayCallback(callback) || !PortalTargeting.intercepts()) return;
        PortalTargeting.click(Action.PICK);
        callback.cancel();
    }

    @Inject(method = "func_147116_af", at = @At("HEAD"), cancellable = true)
    private void ipclassic$attack(CallbackInfo callback) {
        if (ipclassic$displayCallback(callback) || !PortalTargeting.intercepts()) return;
        if (leftClickCounter <= 0) PortalTargeting.click(Action.ATTACK);
        callback.cancel();
    }

    @Inject(method = "func_147115_a", at = @At("HEAD"), cancellable = true)
    private void ipclassic$mine(boolean held, CallbackInfo callback) {
        if (ipclassic$displayCallback(callback)) return;
        if (!held || !PortalTargeting.intercepts()) {
            PortalTargeting.stop();
            return;
        }
        Minecraft.getMinecraft().playerController.resetBlockRemoving();
        if (leftClickCounter <= 0) PortalTargeting.click(Action.MINE);
        callback.cancel();
    }
}
