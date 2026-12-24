package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import dev.immersiveportals.classic.server.PortalInteraction;

@Mixin(ContainerWorkbench.class)
public abstract class MixinPortalWorkbench {

    /*
     * Player API moves the native opening call. Bind the actual workbench before its first recipe lookup.
     */
    @ModifyVariable(
        method = "<init>(Lnet/minecraft/entity/player/InventoryPlayer;Lnet/minecraft/world/World;III)V",
        at = @At(value = "LOAD", ordinal = 0),
        argsOnly = true,
        index = 2)
    private World ipclassic$workbench(World original, InventoryPlayer inventory, World world, int x, int y, int z) {
        return inventory.player instanceof EntityPlayerMP player && original == player.worldObj
            ? PortalInteraction.blockWorld(player, original, x, y, z)
            : original;
    }
}
