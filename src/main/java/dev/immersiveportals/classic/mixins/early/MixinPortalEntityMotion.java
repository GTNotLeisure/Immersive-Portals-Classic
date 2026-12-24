package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.Entity;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import dev.immersiveportals.classic.travel.PortalTravel;

@Mixin(World.class)
public abstract class MixinPortalEntityMotion {

    // A forced chunk membership refresh also writes lastTickPos, but never invokes onUpdate.
    @WrapWithCondition(
        method = "updateEntityWithOptionalForce",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/Entity;onUpdate()V"))
    private boolean ipclassic$beforeEntityUpdate(Entity entity) {
        // A newly dispensed projectile can already be beyond the muzzle plane. Resolve that segment first.
        if (PortalTravel.launching(entity)) return false;
        if (entity.worldObj instanceof WorldServer world) PortalTravel.captureMotion(world, entity);
        return true;
    }
}
