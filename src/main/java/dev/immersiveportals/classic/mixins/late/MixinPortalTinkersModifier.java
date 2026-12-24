package dev.immersiveportals.classic.mixins.late;

import net.minecraft.block.Block;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import dev.immersiveportals.classic.server.PortalInteraction;
import tconstruct.library.tools.ToolCore;
import tconstruct.tools.TActiveOmniMod;

@Mixin(value = TActiveOmniMod.class, remap = false)
public abstract class MixinPortalTinkersModifier {

    @ModifyExpressionValue(
        method = "autoSmelt",
        at = @At(
            value = "FIELD",
            remap = true,
            target = "Lnet/minecraft/entity/EntityLivingBase;worldObj:Lnet/minecraft/world/World;"),
        require = 2)
    private World ipclassic$smelting(World world, ToolCore tool, NBTTagCompound tags, ItemStack stack, int x, int y,
        int z, EntityLivingBase entity) {
        return entity instanceof EntityPlayer player ? PortalInteraction.blockWorld(player, world, x, y, z) : world;
    }

    @WrapWithCondition(
        method = "autoSmelt",
        at = @At(value = "INVOKE", remap = true, target = "Lnet/minecraft/world/World;playAuxSFX(IIIII)V"))
    private boolean ipclassic$breakEffect(World world, int event, int x, int y, int z, int data, ToolCore tool,
        NBTTagCompound tags, ItemStack stack, int bx, int by, int bz, EntityLivingBase entity) {
        return event != 2001 || !PortalInteraction.active(entity, world) || x != bx || y != by || z != bz;
    }

    @ModifyExpressionValue(
        method = "afterBlockBreak",
        at = @At(
            value = "FIELD",
            remap = true,
            target = "Lnet/minecraft/entity/EntityLivingBase;worldObj:Lnet/minecraft/world/World;"),
        require = 1)
    private World ipclassic$slime(World world, ToolCore tool, ItemStack stack, Block block, int x, int y, int z,
        EntityLivingBase entity) {
        return entity instanceof EntityPlayer player ? PortalInteraction.blockWorld(player, world, x, y, z) : world;
    }
}
