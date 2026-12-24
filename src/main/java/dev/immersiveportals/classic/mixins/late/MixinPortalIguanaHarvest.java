package dev.immersiveportals.classic.mixins.late;

import net.minecraft.block.Block;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.server.PortalInteraction;
import iguanaman.iguanatweakstconstruct.leveling.LevelingActiveToolMod;
import tconstruct.library.tools.ToolCore;

@Mixin(value = LevelingActiveToolMod.class, remap = false)
public abstract class MixinPortalIguanaHarvest {

    @ModifyExpressionValue(
        method = "beforeBlockBreak",
        at = @At(
            value = "FIELD",
            remap = true,
            target = "Lnet/minecraft/entity/EntityLivingBase;worldObj:Lnet/minecraft/world/World;"),
        require = 1)
    private World ipclassic$leveling(World world, ToolCore tool, ItemStack stack, int x, int y, int z,
        EntityLivingBase entity) {
        return entity instanceof EntityPlayer player ? PortalInteraction.blockWorld(player, world, x, y, z) : world;
    }

    @WrapOperation(
        method = "beforeBlockBreak",
        at = @At(
            value = "INVOKE",
            remap = true,
            target = "Lnet/minecraft/world/World;getBlock(III)Lnet/minecraft/block/Block;"),
        require = 1)
    private Block ipclassic$resident(World world, int x, int y, int z, Operation<Block> read, ToolCore tool,
        ItemStack stack, int bx, int by, int bz, EntityLivingBase entity) {
        if (world instanceof WorldServer server && PortalInteraction.active(entity, world)
            && !new Cell(server, x, y, z).loaded()) return Blocks.air;
        return read.call(world, x, y, z);
    }
}
