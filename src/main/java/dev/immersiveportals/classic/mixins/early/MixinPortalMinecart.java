package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityMinecart;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.client.SceneActors;

@Mixin(EntityMinecart.class)
public abstract class MixinPortalMinecart extends Entity implements SceneActors.CartArrival {

    @Shadow
    private int turnProgress;

    @Unique
    private int ipclassic$firstMoveUntil;

    protected MixinPortalMinecart(World world) {
        super(world);
    }

    @Override
    public void ipclassic$arrive(boolean moving) {
        turnProgress = 0;
        ipclassic$firstMoveUntil = moving ? ticksExisted + 4 : 0;
    }

    @Inject(method = "setPositionAndRotation2", at = @At("RETURN"))
    private void ipclassic$firstMove(double x, double y, double z, float yaw, float pitch, int steps, CallbackInfo ci) {
        if (ipclassic$firstMoveUntil == 0) return;
        if (ticksExisted > ipclassic$firstMoveUntil) {
            ipclassic$firstMoveUntil = 0;
            return;
        }
        /**
         * Ignore rotation-only packets and the 1/32-block rounding of the spawn position.
         */
        double distanceSquared = getDistanceSq(x, y, z);
        if (steps <= 0 || distanceSquared < 1.0 / 256) return;
        ipclassic$firstMoveUntil = 0;
        double speedSquared = motionX * motionX + motionY * motionY + motionZ * motionZ;
        if (steps == 3 && turnProgress == 5 && distanceSquared <= 4 * speedSquared) turnProgress = 2;
    }
}
