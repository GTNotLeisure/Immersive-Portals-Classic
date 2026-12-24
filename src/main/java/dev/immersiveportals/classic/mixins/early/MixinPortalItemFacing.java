package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemBed;
import net.minecraft.item.ItemDoor;
import net.minecraft.item.ItemSign;
import net.minecraft.item.ItemSkull;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.server.PortalInteraction;

@Mixin({ ItemBed.class, ItemDoor.class, ItemSign.class, ItemSkull.class })
public abstract class MixinPortalItemFacing {

    @ModifyExpressionValue(
        method = "onItemUse",
        at = @At(value = "FIELD", target = "Lnet/minecraft/entity/player/EntityPlayer;rotationYaw:F"))
    private float ipclassic$placementYaw(float yaw, ItemStack stack, EntityPlayer placer, World world) {
        return PortalInteraction.placementYaw(placer, world, yaw);
    }
}
