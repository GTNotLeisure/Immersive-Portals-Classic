package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.BlockAnvil;
import net.minecraft.block.BlockChest;
import net.minecraft.block.BlockCocoa;
import net.minecraft.block.BlockDoublePlant;
import net.minecraft.block.BlockEndPortalFrame;
import net.minecraft.block.BlockEnderChest;
import net.minecraft.block.BlockFenceGate;
import net.minecraft.block.BlockFurnace;
import net.minecraft.block.BlockLever;
import net.minecraft.block.BlockPumpkin;
import net.minecraft.block.BlockRedstoneDiode;
import net.minecraft.block.BlockSkull;
import net.minecraft.block.BlockStairs;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.server.PortalInteraction;

@Mixin({ BlockAnvil.class, BlockChest.class, BlockCocoa.class, BlockDoublePlant.class, BlockEnderChest.class,
    BlockEndPortalFrame.class, BlockFenceGate.class, BlockFurnace.class, BlockLever.class, BlockPumpkin.class,
    BlockRedstoneDiode.class, BlockSkull.class, BlockStairs.class })
public abstract class MixinPortalBlockFacing {

    @ModifyExpressionValue(
        method = "onBlockPlacedBy",
        at = @At(value = "FIELD", target = "Lnet/minecraft/entity/EntityLivingBase;rotationYaw:F"))
    private float ipclassic$placementYaw(float yaw, World world, int x, int y, int z, EntityLivingBase placer) {
        return PortalInteraction.placementYaw(placer, world, yaw);
    }
}
