package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.api.PortalContext;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.server.PortalInteraction;

@Mixin(Item.class)
public abstract class MixinPortalItemRay {

    @Inject(method = "getMovingObjectPositionFromPlayer", at = @At("HEAD"), cancellable = true)
    private void ipclassic$itemRay(World world, EntityPlayer player, boolean liquids,
        CallbackInfoReturnable<MovingObjectPosition> callback) {
        if (world.isRemote) {
            var context = PortalContext.current(player);
            var stack = player.getHeldItem();
            if (context == null || context.world() != world || stack == null || stack.getItem() != (Object) this)
                return;
            var hit = context.hit();
            callback.setReturnValue(PortalRay.collidable(world, hit, liquids, !liquids) ? hit : null);
            return;
        }
        /*
         * A stale ray cannot trace source coordinates in the destination world.
         */
        if (PortalInteraction.using(player, world))
            callback.setReturnValue(PortalInteraction.itemRay((Item) (Object) this, player, world, liquids));
    }

    @Inject(method = "getMovingObjectPositionFromPlayer", at = @At("RETURN"), cancellable = true)
    private void ipclassic$hideRearBlock(World world, EntityPlayer player, boolean liquids,
        CallbackInfoReturnable<MovingObjectPosition> callback) {
        var stack = player.getHeldItem();
        if (stack == null || stack.getItem() != (Object) this || callback.getReturnValue() == null) return;
        var context = PortalContext.current(player);
        if (context != null && context.world() == world) return;
        if (PortalRay.occludedItemHit(player, world, callback.getReturnValue())) callback.setReturnValue(null);
    }
}
