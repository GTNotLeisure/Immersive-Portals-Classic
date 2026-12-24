package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.SgMenus;
import gcewing.sg.guis.DHDTE;
import gcewing.sg.guis.screens.DHDScreen;
import gcewing.sg.tileentities.SGBaseTE;

@Mixin(value = DHDScreen.class, remap = false)
public abstract class MixinPortalDialer {

    @WrapOperation(
        method = "setEnteredAddress",
        at = @At(
            value = "INVOKE",
            target = "Lgcewing/sg/packets/SGChannel;sendEnteredAddressToServer(Lgcewing/sg/guis/DHDTE;Ljava/lang/String;)V"))
    private void ipclassic$input(DHDTE controller, String text, Operation<Void> original) {
        if (!(controller.getWorldObj() instanceof MenuWorld)) original.call(controller, text);
        else if (PortalTileView.owner() == controller) PortalTileView.configure(SgMenus.EDIT, 0, text);
    }

    @WrapOperation(
        method = "sendConnectOrDisconnect",
        at = @At(
            value = "INVOKE",
            target = "Lgcewing/sg/packets/SGChannel;sendConnectOrDisconnectToServer(Lgcewing/sg/tileentities/SGBaseTE;Ljava/lang/String;)V"))
    private void ipclassic$dial(SGBaseTE gate, String text, Operation<Void> original) {
        if (!(gate.getWorldObj() instanceof MenuWorld)) original.call(gate, text);
        else if (PortalTileView.owner() instanceof DHDTE controller && controller.getLinkedStargateTE() == gate)
            PortalTileView.configure(SgMenus.DIAL, 0, text);
    }
}
