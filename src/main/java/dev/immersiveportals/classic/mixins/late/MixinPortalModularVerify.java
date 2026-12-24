package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.tileentity.TileEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.cleanroommc.modularui.factory.TileEntityGuiFactory;

import dev.immersiveportals.classic.compat.PortalTileFactory;

@Mixin(value = TileEntityGuiFactory.class, remap = false)
public abstract class MixinPortalModularVerify {

    @Inject(method = "verifyTile", at = @At("HEAD"), cancellable = true)
    private static void ipclassic$clickedTile(EntityPlayer player, TileEntity tile, CallbackInfo callback) {
        if (player instanceof EntityPlayerMP server && tile != null
            && tile.getWorldObj() != player.worldObj
            && PortalTileFactory.selected(server, tile)) callback.cancel();
    }
}
