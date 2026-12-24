package dev.immersiveportals.classic.mixins.late;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.travel.GravityTransition;
import ganymedes01.etfuturum.entities.EntityNewBoat;
import ganymedes01.etfuturum.entities.EntityNewBoat.Status;

@Mixin(value = EntityNewBoat.class, remap = false)
public abstract class MixinPortalBoatGravity implements GravityTransition.Carrier {

    @Shadow
    private Status status;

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
        method = "updateMotion",
        at = {
            @At(
                value = "FIELD",
                target = "Lganymedes01/etfuturum/entities/EntityNewBoat;motionY:D",
                opcode = Opcodes.PUTFIELD,
                ordinal = 1),
            @At(
                value = "FIELD",
                target = "Lganymedes01/etfuturum/entities/EntityNewBoat;field_70181_x:D",
                opcode = Opcodes.PUTFIELD,
                ordinal = 1) },
        require = 0)
    private void ipclassic$rotateBoatGravity(EntityNewBoat boat, double motionY, Operation<Void> original) {
        if (status != Status.IN_AIR) ipclassic$gravity = null;
        original.call(boat, ipclassic$gravity == null ? motionY : GravityTransition.redirect(boat, motionY, this));
    }
}
