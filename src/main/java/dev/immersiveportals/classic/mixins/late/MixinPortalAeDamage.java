package dev.immersiveportals.classic.mixins.late;

import net.minecraft.block.Block;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import appeng.block.crafting.BlockCraftingUnit;
import dev.immersiveportals.classic.portal.StructureDamage;

@Mixin(value = BlockCraftingUnit.class, remap = false)
public abstract class MixinPortalAeDamage {

    @Inject(
        method = "getDamageValue(Lnet/minecraft/world/World;III)I",
        at = @At("HEAD"),
        remap = true,
        cancellable = true)
    private void ipclassic$readStructureDamage(World world, int x, int y, int z,
        CallbackInfoReturnable<Integer> result) {
        var value = StructureDamage.consume((Block) (Object) this, world, x, y, z);
        if (value != null) result.setReturnValue(value);
    }
}
