package dev.immersiveportals.classic.mixins.early;

import java.util.List;

import net.minecraft.block.BlockEndPortal;
import net.minecraft.entity.Entity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import dev.immersiveportals.classic.travel.EndPortals;

@Mixin(BlockEndPortal.class)
public abstract class MixinPortalEndPortal {

    @Inject(method = "onEntityCollidedWithBlock", at = @At("HEAD"), cancellable = true)
    private void ipclassic$waitForConversion(World world, int x, int y, int z, Entity entity, CallbackInfo ci) {
        if (EndPortals.pending(world, x, y, z)) ci.cancel();
    }

    @Inject(method = "addCollisionBoxesToList", at = @At("RETURN"))
    private void ipclassic$temporaryFloor(World world, int x, int y, int z, AxisAlignedBB mask,
        List<AxisAlignedBB> boxes, Entity entity, CallbackInfo ci) {
        if (entity == null || !EndPortals.pending(world, x, y, z)) return;
        var floor = AxisAlignedBB.getBoundingBox(x, y, z, x + 1, y + EndPortals.HEIGHT, z + 1);
        if (floor.intersectsWith(mask)) boxes.add(floor);
    }

    /**
     * Other hooks may cancel vanilla placement checks while leaving a complete portal in the world.
     */
    @WrapMethod(method = "onBlockAdded")
    private void ipclassic$convertEndPortal(World world, int x, int y, int z, Operation<Void> original) {
        original.call(world, x, y, z);
        EndPortals.queue(world, x, y, z);
    }
}
