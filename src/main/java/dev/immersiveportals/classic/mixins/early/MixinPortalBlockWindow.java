package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.server.management.ItemInWorldManager;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.server.PortalMenuTravel;

@Mixin(ItemInWorldManager.class)
public abstract class MixinPortalBlockWindow {

    @Inject(method = "activateBlockOrUseItem", at = @At("RETURN"))
    private void ipclassic$rememberWindow(EntityPlayer player, World world, ItemStack held, int x, int y, int z,
        int side, float hitX, float hitY, float hitZ, CallbackInfoReturnable<Boolean> callback) {
        if (player instanceof EntityPlayerMP server && player.openContainer != player.inventoryContainer
            && world == player.worldObj
            && callback.getReturnValueZ()) PortalMenuTravel.remember(server, x, y, z);
    }
}
