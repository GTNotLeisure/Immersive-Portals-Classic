package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.item.EntityBoat;
import net.minecraft.entity.item.EntityFallingBlock;
import net.minecraft.entity.item.EntityMinecart;
import net.minecraft.entity.item.EntityTNTPrimed;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.projectile.EntityArrow;
import net.minecraft.entity.projectile.EntityThrowable;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.travel.GravityTransition;
import dev.immersiveportals.classic.travel.PortalVehicles;

@Mixin({ EntityTNTPrimed.class, EntityXPOrb.class, EntityFallingBlock.class, EntityArrow.class, EntityThrowable.class,
    EntityMinecart.class, EntityBoat.class })
public abstract class MixinPortalAirGravity implements GravityTransition.Carrier {

    @Unique
    private GravityTransition ipclassic$gravity;

    @Override
    public GravityTransition ipclassic$getGravity() {
        return ipclassic$gravity;
    }

    @Override
    public void ipclassic$setGravity(GravityTransition transition) {
        ipclassic$gravity = transition;
    }

    @WrapOperation(
        method = "onUpdate",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/entity/item/EntityMinecart;motionY:D",
            opcode = Opcodes.PUTFIELD,
            ordinal = 0),
        require = 0)
    private void ipclassic$rotateCartGravity(EntityMinecart cart, double motionY, Operation<Void> original) {
        if (ipclassic$gravity != null && PortalVehicles.onRail(cart)) ipclassic$gravity = null;
        original.call(cart, ipclassic$gravity == null ? motionY : GravityTransition.redirect(cart, motionY, this));
    }

    /**
     * The boat combines gravity and buoyancy in one write. Reuse its five-slice immersion measurement.
     */
    @WrapOperation(
        method = "onUpdate",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/entity/item/EntityBoat;motionY:D",
            opcode = Opcodes.PUTFIELD,
            ordinal = 2),
        require = 0)
    private void ipclassic$rotateBoatGravity(EntityBoat boat, double motionY, Operation<Void> original,
        @Local(ordinal = 0) double immersion) {
        if (immersion > 0) ipclassic$gravity = null;
        original.call(boat, ipclassic$gravity == null ? motionY : GravityTransition.redirect(boat, motionY, this));
    }

    @WrapOperation(
        method = "onUpdate",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/entity/item/EntityTNTPrimed;motionY:D",
            opcode = Opcodes.PUTFIELD,
            ordinal = 0),
        require = 0)
    private void ipclassic$rotateChargeGravity(EntityTNTPrimed entity, double motionY, Operation<Void> original) {
        original.call(entity, ipclassic$gravity == null ? motionY : GravityTransition.redirect(entity, motionY, this));
    }

    @WrapOperation(
        method = "onUpdate",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/entity/item/EntityXPOrb;motionY:D",
            opcode = Opcodes.PUTFIELD,
            ordinal = 0),
        require = 0)
    private void ipclassic$rotateOrbGravity(EntityXPOrb entity, double motionY, Operation<Void> original) {
        original.call(entity, ipclassic$gravity == null ? motionY : GravityTransition.redirect(entity, motionY, this));
    }

    @WrapOperation(
        method = "onUpdate",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/entity/item/EntityFallingBlock;motionY:D",
            opcode = Opcodes.PUTFIELD,
            ordinal = 0),
        require = 0)
    private void ipclassic$rotateFallingBlockGravity(EntityFallingBlock entity, double motionY,
        Operation<Void> original) {
        original.call(entity, ipclassic$gravity == null ? motionY : GravityTransition.redirect(entity, motionY, this));
    }

    @WrapOperation(
        method = "onUpdate",
        slice = @Slice(
            from = @At(value = "INVOKE", target = "Lnet/minecraft/entity/projectile/EntityArrow;isInWater()Z")),
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/entity/projectile/EntityArrow;motionY:D",
            opcode = Opcodes.PUTFIELD,
            ordinal = 1),
        require = 0)
    private void ipclassic$rotateArrowGravity(EntityArrow entity, double motionY, Operation<Void> original) {
        original.call(entity, ipclassic$gravity == null ? motionY : GravityTransition.redirect(entity, motionY, this));
    }

    @WrapOperation(
        method = "onUpdate",
        slice = @Slice(
            from = @At(value = "INVOKE", target = "Lnet/minecraft/entity/projectile/EntityThrowable;isInWater()Z")),
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/entity/projectile/EntityThrowable;motionY:D",
            opcode = Opcodes.PUTFIELD,
            ordinal = 1),
        require = 0)
    private void ipclassic$rotateThrowableGravity(EntityThrowable entity, double motionY, Operation<Void> original) {
        original.call(entity, ipclassic$gravity == null ? motionY : GravityTransition.redirect(entity, motionY, this));
    }
}
