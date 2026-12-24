package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityEnderPearl;
import net.minecraft.entity.projectile.EntityArrow;
import net.minecraft.entity.projectile.EntityFireball;
import net.minecraft.entity.projectile.EntityThrowable;
import net.minecraft.util.MovingObjectPosition;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.travel.PortalPearls;
import dev.immersiveportals.classic.travel.PortalProjectiles;

@Mixin({ EntityArrow.class, EntityThrowable.class, EntityFireball.class })
public abstract class MixinPortalProjectile implements PortalProjectiles.Deferred {

    @Unique
    private PortalProjectiles.Impact ipclassic$impact;

    @Override
    public PortalProjectiles.Impact ipclassic$getImpact() {
        return ipclassic$impact;
    }

    @Override
    public void ipclassic$setImpact(PortalProjectiles.Impact impact) {
        ipclassic$impact = impact;
    }

    @Inject(
        method = "onUpdate",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/World;getEntitiesWithinAABBExcludingEntity(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/AxisAlignedBB;)Ljava/util/List;"),
        cancellable = true,
        require = 0)
    private void ipclassic$beforeImpact(CallbackInfo callback, @Local(ordinal = 0) MovingObjectPosition terrain) {
        var entity = (Entity) (Object) this;
        if (entity instanceof EntityEnderPearl pearl) PortalPearls.advance(pearl);
        if (!entity.worldObj.isRemote && PortalProjectiles.defer(entity, terrain)) callback.cancel();
    }
}
