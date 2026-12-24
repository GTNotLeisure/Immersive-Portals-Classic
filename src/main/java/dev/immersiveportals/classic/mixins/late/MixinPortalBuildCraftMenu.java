package dev.immersiveportals.classic.mixins.late;

import net.minecraft.tileentity.TileEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import buildcraft.BuildCraftMod;
import buildcraft.core.lib.network.Packet;
import buildcraft.core.lib.network.command.PacketCommand;
import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.BuildCraftMenu;

@Mixin(value = BuildCraftMod.class, remap = false)
public abstract class MixinPortalBuildCraftMenu {

    @Inject(method = "sendToServer", at = @At("HEAD"), cancellable = true)
    private void ipclassic$menuCommand(Packet packet, CallbackInfo callback) {
        if (!(packet instanceof PacketCommand command) || !(command.target instanceof TileEntity tile)
            || !(tile.getWorldObj() instanceof MenuWorld)) return;
        callback.cancel();
        if (PortalTileView.adapter(tile) instanceof BuildCraftMenu menu)
            menu.send(command.command, ((AccessorPortalBuildCraftCommand) command).ipclassic$writer());
    }
}
