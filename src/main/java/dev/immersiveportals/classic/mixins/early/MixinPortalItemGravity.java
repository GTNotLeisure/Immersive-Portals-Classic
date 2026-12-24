package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.item.EntityItem;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.travel.GravityTransition;
import dev.immersiveportals.classic.travel.ItemPhase;
import dev.immersiveportals.classic.travel.PortalPickup;

@Mixin(EntityItem.class)
public abstract class MixinPortalItemGravity implements GravityTransition.Carrier, ItemPhase.Holder {

    @Unique
    private GravityTransition ipclassic$gravity;

    @Unique
    private boolean ipclassic$phaseKnown;

    @Unique
    private float ipclassic$bobOffset;

    @Override
    public boolean ipclassic$phaseKnown() {
        return ipclassic$phaseKnown;
    }

    @Override
    public void ipclassic$setPhaseKnown(boolean known) {
        ipclassic$phaseKnown = known;
        if (!known) ipclassic$bobOffset = 0;
    }

    @Override
    public float ipclassic$bobOffset() {
        return ipclassic$bobOffset;
    }

    @Override
    public void ipclassic$setBobOffset(float offset) {
        ipclassic$bobOffset = offset;
    }

    @ModifyVariable(method = "combineItems", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private EntityItem ipclassic$mergeCandidate(EntityItem other) {
        var self = (EntityItem) (Object) this;
        // Vanilla rejects a self-merge before reading either stack or changing the surviving item.
        return PortalPickup.canMerge(self, other) ? other : self;
    }

    @WrapOperation(
        method = "combineItems",
        at = @At(value = "FIELD", target = "Lnet/minecraft/entity/item/EntityItem;age:I", opcode = Opcodes.PUTFIELD),
        require = 0)
    private void ipclassic$mergedAge(EntityItem survivor, int age, Operation<Void> original) {
        int before = survivor.age;
        original.call(survivor, age);
        if (before != survivor.age && !survivor.worldObj.isRemote && survivor instanceof ItemPhase.Holder phase)
            phase.ipclassic$setPhaseKnown(false);
    }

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
            target = "Lnet/minecraft/entity/item/EntityItem;motionY:D",
            opcode = Opcodes.PUTFIELD,
            ordinal = 0),
        require = 0)
    private void ipclassic$rotateGravity(EntityItem entity, double motionY, Operation<Void> original) {
        original.call(entity, ipclassic$gravity == null ? motionY : GravityTransition.redirect(entity, motionY, this));
    }
}
