package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import net.minecraft.util.Session;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.PortalTravelGui.MovementHistory;
import dev.immersiveportals.classic.travel.PortalCollision;
import dev.immersiveportals.classic.travel.PortalMotion;

@Mixin(EntityClientPlayerMP.class)
public abstract class MixinPortalArrival extends EntityPlayerSP implements MovementHistory {

    @Shadow
    private boolean wasSneaking;

    @Shadow
    private boolean wasSprinting;

    @Shadow
    private double oldPosX;
    @Shadow
    private double oldMinY;
    @Shadow
    private double oldPosY;
    @Shadow
    private double oldPosZ;
    @Shadow
    private float oldRotationYaw;
    @Shadow
    private float oldRotationPitch;
    @Shadow
    private int ticksSinceMovePacket;

    @Unique
    private PortalMotion ipclassic$entryStep;
    @Unique
    private int ipclassic$entryCorrection;

    protected MixinPortalArrival(Minecraft game, World world, Session session, int dimension) {
        super(game, world, session, dimension);
    }

    @Override
    public void ipclassic$carryMovementHistory(EntityClientPlayerMP previous, boolean controlsRestored) {
        var source = (MixinPortalArrival) (Object) previous;
        /*
         * The same server player still needs a C0B stop action for a key released during transfer.
         */
        wasSneaking = source.wasSneaking;
        wasSprinting = source.wasSprinting;
        if (!controlsRestored) return;
        if (previous instanceof AccessorPortalLiving before && this instanceof AccessorPortalLiving after
            && after.ipclassic$jumpTicks() == 0
            && before.ipclassic$jumpTicks() > 0) after.ipclassic$setJumpTicks(before.ipclassic$jumpTicks());
        /*
         * EntityPlayer refreshes native sprint acceleration after the first airborne move.
         */
        if (isSprinting() && source.isSprinting()
            && speedInAir == source.speedInAir
            && jumpMovementFactor == speedInAir
            && source.jumpMovementFactor == (float) (speedInAir + speedInAir * .3D))
            jumpMovementFactor = source.jumpMovementFactor;
        if (sprintToggleTimer == 0) sprintToggleTimer = source.sprintToggleTimer;
        if (flyToggleTimer == 0 && capabilities.allowFlying && source.capabilities.allowFlying)
            flyToggleTimer = source.flyToggleTimer;
    }

    @Override
    public void ipclassic$acknowledgePosition(S08PacketPlayerPosLook packet, PortalMotion step, boolean ready) {
        ipclassic$entryStep = null;
        if (isRiding() || riddenByEntity != null
            || isPlayerSleeping()
            || packet.func_148929_h()
            || posX != packet.func_148932_c()
            || posY != packet.func_148928_d()
            || posZ != packet.func_148933_e()) return;
        /*
         * A turn during S07 still needs a look packet after vanilla sends the S08 angles.
         */
        oldPosX = posX;
        oldMinY = boundingBox.minY;
        oldPosY = posY;
        oldPosZ = posZ;
        oldRotationYaw = packet.func_148931_f();
        oldRotationPitch = packet.func_148930_g();
        ticksSinceMovePacket = 0;
        if (step == null || step.boundary()
            || !step.gravity()
                .isIdentity()
            || step.fallDistance() != 0
            || step.velocity()
                .y() > 0)
            return;
        if (ready) ipclassic$restoreSupport();
        else {
            ipclassic$entryStep = step;
            ipclassic$entryCorrection = PortalHandoff.correction();
        }
    }

    @Unique
    private void ipclassic$restoreSupport() {
        if (onGround || capabilities.isFlying
            || noClip
            || isRiding()
            || riddenByEntity != null
            || isPlayerSleeping()
            || !(width > 0 && width <= 32)
            || !(height > 0 && height <= 64)) return;
        var sweep = boundingBox.addCoord(0, -1e-6, 0);
        for (var obstacle : PortalCollision
            .merge(worldObj, this, sweep, worldObj.getCollidingBoundingBoxes(this, sweep))) {
            if (obstacle.calculateYOffset(boundingBox, -1e-6) > -1e-6) {
                onGround = true;
                return;
            }
        }
    }

    @Inject(method = "onUpdate", at = @At("HEAD"), cancellable = true)
    private void ipclassic$waitForPosition(CallbackInfo ci) {
        var player = (EntityClientPlayerMP) (Object) this;
        if (PortalHandoff.awaitingPosition(player.dimension)) {
            ipclassic$entryStep = null;
            ci.cancel();
            return;
        }
        /*
         * A late S26 may arrive between acknowledgement and the first move.
         */
        var step = ipclassic$entryStep;
        if (step == null) return;
        ipclassic$entryStep = null;
        if (ipclassic$entryCorrection != PortalHandoff.correction() || !PortalHandoff.pending()
            || Minecraft.getMinecraft().thePlayer != player
            || !isEntityAlive()
            || posX != oldPosX
            || posY != oldPosY
            || posZ != oldPosZ
            || boundingBox.minY != oldMinY
            || motionY != step.velocity()
                .y()
            || !PortalHandoff.landingReady(player)) return;
        ipclassic$restoreSupport();
    }
}
