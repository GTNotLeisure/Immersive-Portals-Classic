package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.BlockDispenser;
import net.minecraft.block.BlockDropper;
import net.minecraft.dispenser.IBehaviorDispenseItem;
import net.minecraft.dispenser.IBlockSource;
import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.server.PortalDispense;

@Mixin({ BlockDispenser.class, BlockDropper.class })
public abstract class MixinPortalDispense {

    @WrapOperation(
        method = "func_149941_e",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/dispenser/IBehaviorDispenseItem;dispense(Lnet/minecraft/dispenser/IBlockSource;Lnet/minecraft/item/ItemStack;)Lnet/minecraft/item/ItemStack;"),
        require = 1)
    private ItemStack ipclassic$dispense(IBehaviorDispenseItem behavior, IBlockSource source, ItemStack stack,
        Operation<ItemStack> original) {
        return PortalDispense.dispense(source, stack, () -> original.call(behavior, source, stack));
    }
}
