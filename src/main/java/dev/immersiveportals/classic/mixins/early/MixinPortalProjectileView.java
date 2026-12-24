package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.EntityArrow;
import net.minecraft.entity.projectile.EntityFireball;
import net.minecraft.entity.projectile.EntityThrowable;
import net.minecraft.util.MovingObjectPosition;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.travel.PortalProjectiles;

@Mixin({ EntityArrow.class, EntityThrowable.class, EntityFireball.class })
public abstract class MixinPortalProjectileView {

    @Inject(
        method = "onUpdate",
        at = { @At(
            value = "INVOKE_ASSIGN",
            target = "Lnet/minecraft/world/World;func_147447_a(Lnet/minecraft/util/Vec3;Lnet/minecraft/util/Vec3;ZZZ)Lnet/minecraft/util/MovingObjectPosition;"),
            @At(
                value = "INVOKE_ASSIGN",
                target = "Lnet/minecraft/world/World;rayTraceBlocks(Lnet/minecraft/util/Vec3;Lnet/minecraft/util/Vec3;)Lnet/minecraft/util/MovingObjectPosition;") },
        cancellable = true,
        require = 0)
    private void ipclassic$holdLocalImpact(CallbackInfo callback, @Local(ordinal = 0) MovingObjectPosition terrain) {
        var entity = (Entity) (Object) this;
        if (entity.worldObj.isRemote && PortalProjectiles.defer(entity, terrain)) callback.cancel();
    }
}
