package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.EntityLivingBase;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.travel.GravityTransition;

@Mixin(EntityLivingBase.class)
public abstract class MixinPortalLivingGravity implements GravityTransition.Carrier {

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

    // The first two assignments after the chunk check are the unloaded-client fallback. The third applies
    // gravity. Intercept the computed value so Galacticraft and other gravity modifiers still run.
    @WrapOperation(
        method = "moveEntityWithHeading",
        slice = @Slice(from = @At(value = "FIELD", target = "Lnet/minecraft/world/chunk/Chunk;isChunkLoaded:Z")),
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/entity/EntityLivingBase;motionY:D",
            opcode = Opcodes.PUTFIELD,
            ordinal = 2),
        require = 0)
    private void ipclassic$rotateGravity(EntityLivingBase entity, double motionY, Operation<Void> original) {
        original.call(entity, ipclassic$gravity == null ? motionY : GravityTransition.redirect(entity, motionY, this));
    }
}
