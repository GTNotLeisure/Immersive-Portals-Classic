package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.brandon3055.draconicevolution.common.container.ContainerDataSync;
import com.brandon3055.draconicevolution.common.network.TileObjectPacket;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import dev.immersiveportals.classic.compat.ReactorMenu;

@Mixin(value = TileObjectPacket.Handler.class, remap = false)
public abstract class MixinPortalReactorPacket {

    /*
     * Neither direction carries a window ID. The isolated window has its own sequenced display and button messages.
     */
    @WrapWithCondition(
        method = "onMessage(Lcom/brandon3055/draconicevolution/common/network/TileObjectPacket;Lcpw/mods/fml/common/network/simpleimpl/MessageContext;)Lcpw/mods/fml/common/network/simpleimpl/IMessage;",
        at = @At(
            value = "INVOKE",
            target = "Lcom/brandon3055/draconicevolution/common/container/ContainerDataSync;receiveSyncData(II)V"),
        require = 2)
    private boolean ipclassic$native(ContainerDataSync menu, int key, int value) {
        return !ReactorMenu.isolated(menu);
    }
}
