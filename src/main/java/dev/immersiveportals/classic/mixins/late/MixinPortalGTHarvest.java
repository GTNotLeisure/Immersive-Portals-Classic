package dev.immersiveportals.classic.mixins.late;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraftforge.event.entity.player.PlayerEvent;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.api.PortalHarvest;
import dev.immersiveportals.classic.server.PortalInteraction;
import gregtech.api.items.MetaGeneratedTool;

@Mixin(value = MetaGeneratedTool.class, remap = false)
public abstract class MixinPortalGTHarvest implements PortalHarvest {

    @Override
    public boolean onPortalStartBreak(ItemStack stack, PortalHarvest.Action action) {
        var player = action.player();
        var target = action.target();
        if (stack.getItem() != (Object) this || !PortalInteraction.active(player, target.world())) return false;
        return stack.getItem()
            .onBlockStartBreak(stack, target.x(), target.y(), target.z(), player);
    }

    @ModifyExpressionValue(
        method = "onBlockStartBreak",
        at = @At(
            value = "FIELD",
            remap = true,
            target = "Lnet/minecraft/entity/player/EntityPlayer;worldObj:Lnet/minecraft/world/World;"),
        require = 1)
    private World ipclassic$harvestWorld(World world, ItemStack stack, int x, int y, int z, EntityPlayer player) {
        return PortalInteraction.blockWorld(player, world, x, y, z);
    }

    @ModifyExpressionValue(
        method = "onBlockBreakSpeedEvent",
        at = @At(
            value = "FIELD",
            remap = true,
            target = "Lnet/minecraft/entity/player/EntityPlayer;worldObj:Lnet/minecraft/world/World;"),
        require = 1)
    private World ipclassic$miningWorld(World world, float speed, ItemStack stack, EntityPlayer player, Block block,
        int x, int y, int z, int metadata, PlayerEvent.BreakSpeed event) {
        return PortalInteraction.blockWorld(player, world, x, y, z);
    }
}
