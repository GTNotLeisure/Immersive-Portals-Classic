package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.FlaskMenu;
import gtPlusPlus.core.gui.machine.GUIVolumetricFlaskSetter;
import gtPlusPlus.core.network.packet.PacketVolumetricFlaskGui;
import gtPlusPlus.core.tileentities.general.TileEntityVolumetricFlaskSetter;

@Mixin(value = GUIVolumetricFlaskSetter.class, remap = false)
public abstract class MixinPortalFlaskScreen {

    @Shadow
    @Final
    private TileEntityVolumetricFlaskSetter mTile;

    @WrapWithCondition(
        method = "sendUpdateToServer",
        at = @At(
            value = "INVOKE",
            target = "LgtPlusPlus/core/handler/PacketHandler;sendToServer(Lcpw/mods/fml/common/network/simpleimpl/IMessage;)V"))
    private boolean ipclassic$send(IMessage message) {
        if (!(mTile.getWorldObj() instanceof MenuWorld)) return true;
        if (message instanceof PacketVolumetricFlaskGui packet
            && PortalTileView.adapter(mTile) instanceof FlaskMenu menu) menu.send(packet.getCustomValue());
        return false;
    }

    /*
     * The native progress packet carries a short. The isolated window has the full signed capacity.
     */
    @ModifyExpressionValue(
        method = "*",
        at = @At(value = "FIELD", target = "LgtPlusPlus/core/container/ContainerVolumetricFlaskSetter;mCustomValue:I"),
        require = 1)
    private int ipclassic$capacity(int value) {
        return mTile.getWorldObj() instanceof MenuWorld ? mTile.getCustomValue() : value;
    }
}
