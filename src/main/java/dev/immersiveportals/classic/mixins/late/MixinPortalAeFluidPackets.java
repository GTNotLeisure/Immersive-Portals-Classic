package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.glodblock.github.network.wrapper.FCNetworkWrapper;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import dev.immersiveportals.classic.compat.AeFluidMenus;
import dev.immersiveportals.classic.compat.AeFluidMenus.Guarded;
import dev.immersiveportals.classic.compat.MachineMenus;

@Mixin(value = FCNetworkWrapper.class, remap = false)
public abstract class MixinPortalAeFluidPackets implements Guarded {

    @Inject(method = "sendToServer", at = @At("HEAD"), cancellable = true)
    private void ipclassic$bindAction(IMessage message, CallbackInfo callback) {
        if (FMLCommonHandler.instance()
            .getEffectiveSide()
            .isClient() && AeFluidMenus.forward(message)) callback.cancel();
    }

    // Keep each original handler's class name in the Netty pipeline. Only wrap its server dispatch.
    @ModifyArg(
        method = "addServerHandlerAfter",
        at = @At(
            value = "INVOKE",
            target = "Lcom/glodblock/github/network/wrapper/FCNetworkWrapper;getHandlerWrapper(Lcpw/mods/fml/common/network/simpleimpl/IMessageHandler;Lcpw/mods/fml/relauncher/Side;Ljava/lang/Class;)Lcpw/mods/fml/common/network/simpleimpl/SimpleChannelHandlerWrapper;"),
        index = 0)
    private IMessageHandler<IMessage, IMessage> ipclassic$guard(IMessageHandler<IMessage, IMessage> original) {
        return (message, context) -> {
            var player = context.getServerHandler().playerEntity;
            if (MachineMenus.nativePacket(player, player.openContainer, () -> original.onMessage(message, context)))
                return null;
            return original.onMessage(message, context);
        };
    }
}
