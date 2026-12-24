package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.Block;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.server.PortalContainerSession;
import dev.immersiveportals.classic.server.PortalInteraction;
import dev.immersiveportals.classic.server.PortalTileMenus;

@Mixin(EntityPlayer.class)
public abstract class MixinPortalModMenu {

    @Inject(method = "dropPlayerItemWithRandomChoice", at = @At("HEAD"), cancellable = true)
    private void ipclassic$returnInputs(ItemStack stack, boolean random, CallbackInfoReturnable<EntityItem> callback) {
        if (!random && (Object) this instanceof EntityPlayerMP player
            && PortalContainerSession.returnInput(player, stack)) callback.setReturnValue(null);
    }

    // Adventure mode's legacy tool hook lacks a World argument. Substitute only its exact target read.
    @WrapOperation(
        method = "isCurrentToolAdventureModeExempt",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getBlock(III)Lnet/minecraft/block/Block;"))
    private Block ipclassic$adventureTarget(World world, int x, int y, int z, Operation<Block> original) {
        var target = PortalInteraction.blockWorld((EntityPlayer) (Object) this, world, x, y, z);
        return original.call(target, x, y, z);
    }

    // FML's OpenGui message carries coordinates but no dimension. The client looks up the local tile at those
    // coordinates.
    @Inject(method = "openGui", remap = false, at = @At("HEAD"), cancellable = true)
    private void ipclassic$guardModMenu(Object mod, int gui, World world, int x, int y, int z, CallbackInfo callback) {
        if ((Object) this instanceof EntityPlayerMP player
            && PortalTileMenus.intercept(player, mod, gui, world, x, y, z)) callback.cancel();
    }
}
