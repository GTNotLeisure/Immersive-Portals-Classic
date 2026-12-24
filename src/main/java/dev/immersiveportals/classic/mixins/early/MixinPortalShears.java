package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemShears;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.api.PortalHarvest;
import dev.immersiveportals.classic.server.PortalInteraction;

@Mixin(value = ItemShears.class, remap = false, priority = 1100)
public abstract class MixinPortalShears implements PortalHarvest {

    @Override
    public boolean onPortalStartBreak(ItemStack stack, PortalHarvest.Action action) {
        var player = action.player();
        var target = action.target();
        if (stack.getItem() != (Object) this || !action.current()) return false;
        var shears = player.worldObj == target.world() ? stack.getItem() : Items.shears;
        return shears.onBlockStartBreak(stack, target.x(), target.y(), target.z(), player);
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

}
