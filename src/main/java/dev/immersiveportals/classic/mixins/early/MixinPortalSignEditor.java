package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.gui.inventory.GuiEditSign;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.network.Packet;
import net.minecraft.tileentity.TileEntitySign;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import dev.immersiveportals.classic.server.PortalSigns;

@Mixin(GuiEditSign.class)
public abstract class MixinPortalSignEditor {

    @Shadow
    private TileEntitySign tileSign;

    @WrapWithCondition(
        method = "onGuiClosed",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/network/NetHandlerPlayClient;addToSendQueue(Lnet/minecraft/network/Packet;)V"))
    private boolean ipclassic$routeSign(NetHandlerPlayClient connection, Packet packet) {
        return PortalSigns.sendLocally(tileSign, packet);
    }
}
