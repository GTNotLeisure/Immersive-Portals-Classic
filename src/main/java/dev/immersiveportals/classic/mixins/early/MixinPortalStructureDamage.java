package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.Block;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.portal.StructureDamage;

@Mixin(Block.class)
public abstract class MixinPortalStructureDamage {

    @Inject(method = "getDamageValue", at = @At("HEAD"), cancellable = true)
    private void ipclassic$readStructureDamage(World world, int x, int y, int z,
        CallbackInfoReturnable<Integer> result) {
        var value = StructureDamage.consume((Block) (Object) this, world, x, y, z);
        if (value != null) result.setReturnValue(value);
    }
}
