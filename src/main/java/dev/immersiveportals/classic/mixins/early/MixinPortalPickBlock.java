package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.Block;
import net.minecraft.item.ItemStack;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.immersiveportals.classic.server.PortalPick;

@Mixin(value = Block.class, remap = false)
public abstract class MixinPortalPickBlock {

    @Inject(
        method = "getPickBlock(Lnet/minecraft/util/MovingObjectPosition;Lnet/minecraft/world/World;III)Lnet/minecraft/item/ItemStack;",
        at = @At("HEAD"),
        cancellable = true)
    private void ipclassic$basePick(MovingObjectPosition hit, World world, int x, int y, int z,
        CallbackInfoReturnable<ItemStack> callback) {
        if (world.isRemote) return;
        var target = PortalPick.current((Block) (Object) this, world, x, y, z);
        if (target != null) callback.setReturnValue(PortalPick.blockStack(target));
    }
}
