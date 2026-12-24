package dev.immersiveportals.classic.mixins.early;

import org.spongepowered.asm.mixin.Mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import cpw.mods.fml.common.network.internal.FMLMessage;
import cpw.mods.fml.common.network.internal.OpenGuiHandler;
import dev.immersiveportals.classic.portal.PortalMenuView;
import io.netty.channel.ChannelHandlerContext;

@Mixin(value = OpenGuiHandler.class, remap = false)
public abstract class MixinPortalNativePage {

    @WrapMethod(
        method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lcpw/mods/fml/common/network/internal/FMLMessage$OpenGui;)V")
    private void ipclassic$nativePage(ChannelHandlerContext context, FMLMessage.OpenGui message,
        Operation<Void> original) {
        var page = (AccessorPortalOpenGui) message;
        PortalMenuView.nativePage(
            page.ipclassic$mod(),
            page.ipclassic$window(),
            page.ipclassic$x(),
            page.ipclassic$y(),
            page.ipclassic$z(),
            () -> original.call(context, message));
    }
}
