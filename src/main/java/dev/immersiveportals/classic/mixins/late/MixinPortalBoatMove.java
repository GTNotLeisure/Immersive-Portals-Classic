package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.travel.PortalTravel.PlayerMoves;
import ganymedes01.etfuturum.network.BoatMoveHandler;
import ganymedes01.etfuturum.network.BoatMoveMessage;

@Mixin(value = BoatMoveHandler.class, remap = false)
public abstract class MixinPortalBoatMove {

    /*
     * The hull keeps its entity ID across a local portal. Wait for the rider to acknowledge the exit.
     */
    @Inject(
        method = "onMessage(Lganymedes01/etfuturum/network/BoatMoveMessage;Lcpw/mods/fml/common/network/simpleimpl/MessageContext;)Lcpw/mods/fml/common/network/simpleimpl/IMessage;",
        at = @At("HEAD"),
        cancellable = true)
    private void ipclassic$beforeSteering(BoatMoveMessage message, MessageContext context,
        CallbackInfoReturnable<IMessage> callback) {
        if (context.getServerHandler() instanceof PlayerMoves moves && moves.ipclassic$awaitingPortal())
            callback.setReturnValue(null);
    }
}
