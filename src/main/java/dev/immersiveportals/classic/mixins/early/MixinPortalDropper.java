package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.BlockDropper;
import net.minecraft.inventory.IInventory;
import net.minecraft.tileentity.TileEntityDispenser;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.server.PortalInventories;

@Mixin(BlockDropper.class)
public abstract class MixinPortalDropper {

    @ModifyExpressionValue(
        method = "func_149941_e",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/tileentity/TileEntityHopper;func_145893_b(Lnet/minecraft/world/World;DDD)Lnet/minecraft/inventory/IInventory;"),
        require = 1)
    private IInventory ipclassic$output(IInventory local, World world, int x, int y, int z,
        @Local TileEntityDispenser source) {
        if (local != null || !(world instanceof WorldServer)
            || source.getWorldObj() != world
            || source.xCoord != x
            || source.yCoord != y
            || source.zCoord != z) return local;
        var direction = ForgeDirection.getOrientation(world.getBlockMetadata(x, y, z) & 7);
        // Keep the dropper's native one-item insertion, full-inventory behavior and stack accounting.
        return PortalInventories.output(source, direction);
    }
}
