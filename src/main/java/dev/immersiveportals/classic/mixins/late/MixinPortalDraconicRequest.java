package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.brandon3055.draconicevolution.common.network.ButtonPacket;
import com.brandon3055.draconicevolution.common.network.PlayerDetectorButtonPacket;
import com.brandon3055.draconicevolution.common.network.PlayerDetectorStringPacket;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import dev.immersiveportals.classic.compat.DraconicMenu;
import dev.immersiveportals.classic.compat.MachineMenus;

@Mixin(
    value = { ButtonPacket.Handler.class, PlayerDetectorButtonPacket.Handler.class,
        PlayerDetectorStringPacket.Handler.class },
    remap = false)
public abstract class MixinPortalDraconicRequest {

    @Inject(
        method = "onMessage(Lcpw/mods/fml/common/network/simpleimpl/IMessage;Lcpw/mods/fml/common/network/simpleimpl/MessageContext;)Lcpw/mods/fml/common/network/simpleimpl/IMessage;",
        at = @At("HEAD"),
        cancellable = true)
    private void ipclassic$control(IMessage packet, MessageContext context, CallbackInfoReturnable<IMessage> callback) {
        var player = context.getServerHandler().playerEntity;
        if (DraconicMenu.accepts(player.openContainer, packet)
            && MachineMenus.queueNative(player, target -> DraconicMenu.request(target, packet)))
            callback.setReturnValue(null);
    }
}
