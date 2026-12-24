package dev.immersiveportals.classic.mixins.late;

import net.minecraft.tileentity.TileEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import crazypants.enderio.machine.gui.IContainerWithTileEntity;
import crazypants.enderio.network.PacketUtil;
import dev.immersiveportals.classic.compat.MachineMenus;
import dev.immersiveportals.classic.server.PortalContainerSession;

@Mixin(value = PacketUtil.class, remap = false)
public abstract class MixinPortalEnderMenu {

    /*
     * Ender IO checks the live tile owner after this hook, including any change made during the access check.
     */
    @Inject(method = "isInvalidPacketForGui", at = @At("HEAD"), cancellable = true)
    private static void ipclassic$validate(MessageContext context, TileEntity tile, Class<?> message,
        CallbackInfoReturnable<Boolean> callback) {
        if (tile == null || context.side.isClient()) return;
        var player = context.getServerHandler().playerEntity;
        var menu = player.openContainer;
        if (!(menu instanceof IContainerWithTileEntity)) return;
        if (MachineMenus.isolated(menu)
            || PortalContainerSession.tracked(menu) && !PortalContainerSession.acting(player)
                && !PortalContainerSession.validateClick(player))
            callback.setReturnValue(true);
    }
}
