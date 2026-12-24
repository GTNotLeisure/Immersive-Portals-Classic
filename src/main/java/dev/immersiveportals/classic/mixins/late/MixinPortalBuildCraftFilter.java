package dev.immersiveportals.classic.mixins.late;

import net.minecraft.tileentity.TileEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import buildcraft.core.lib.network.IGuiReturnHandler;
import buildcraft.core.lib.network.PacketGuiReturn;
import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.BuildCraftPipeMenu;

@Mixin(value = PacketGuiReturn.class, remap = false)
public abstract class MixinPortalBuildCraftFilter {

    @Shadow
    private IGuiReturnHandler obj;

    @Shadow
    private byte[] extraData;

    @Inject(method = "sendPacket", at = @At("HEAD"), cancellable = true)
    private void ipclassic$filter(CallbackInfo callback) {
        if (!(obj instanceof TileEntity tile) || !(tile.getWorldObj() instanceof MenuWorld)) return;
        callback.cancel();
        if (PortalTileView.adapter(tile) instanceof BuildCraftPipeMenu menu) menu.filter(obj, extraData);
    }
}
