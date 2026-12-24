package dev.immersiveportals.classic.mixins.early;

import java.util.List;

import net.minecraft.entity.Entity;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.immersiveportals.classic.travel.PortalCargo;
import dev.immersiveportals.classic.travel.PortalCollision;
import dev.immersiveportals.classic.travel.PortalFalls;
import dev.immersiveportals.classic.travel.PortalMotion;
import dev.immersiveportals.classic.travel.PortalTravel;

@Mixin(Entity.class)
public abstract class MixinPortalState implements PortalMotion.VanillaPortalState {

    @Shadow
    protected boolean inPortal;

    @Shadow
    protected int portalCounter;

    @WrapOperation(
        method = "updateFallState",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/Entity;fall(F)V"))
    private void ipclassic$floorContact(Entity entity, float distance, Operation<Void> original) {
        var feet = PortalFalls.candidate(entity, distance);
        if (feet == null) original.call(entity, distance);
        // Keep downstream operation wrappers intact when a failed crossing must deliver the landing.
        else PortalFalls.defer(entity, feet, distance, () -> original.call(entity, distance));
    }

    @Unique
    private int ipclassic$motionRound;

    @Unique
    private boolean ipclassic$detachPending;

    @Override
    public boolean ipclassic$copyDetached(Entity source) {
        ipclassic$detachPending = true;
        try {
            ((Entity) (Object) this).copyDataFrom(source, true);
            // A replacement that skipped the vanilla read cannot guarantee independent tags.
            return !ipclassic$detachPending;
        } finally {
            ipclassic$detachPending = false;
        }
    }

    @ModifyArg(
        method = "copyDataFrom",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/entity/Entity;readFromNBT(Lnet/minecraft/nbt/NBTTagCompound;)V"),
        index = 0)
    private NBTTagCompound ipclassic$detachTags(NBTTagCompound data) {
        if (!ipclassic$detachPending) return data;
        ipclassic$detachPending = false;
        return PortalCargo.detached((Entity) (Object) this, data);
    }

    @Override
    public boolean ipclassic$beginMotion(int round) {
        if (ipclassic$motionRound == round) return false;
        ipclassic$motionRound = round;
        return true;
    }

    // Blocks and machines can move entities outside onUpdate. Observe the first read without a callback allocation.
    @ModifyExpressionValue(
        method = "moveEntity",
        at = @At(value = "FIELD", target = "Lnet/minecraft/entity/Entity;noClip:Z", ordinal = 0),
        require = 0)
    private boolean ipclassic$beforeMovement(boolean noClip) {
        var entity = (Entity) (Object) this;
        if (entity.worldObj instanceof WorldServer server && PortalTravel.needsMotionSample(ipclassic$motionRound)) {
            PortalTravel.captureMotion(server, entity);
        }
        return noClip;
    }

    /*
     * CoFH rewrites the same movement query to a static call with the world as its first argument.
     */
    @WrapOperation(
        method = "moveEntity",
        at = { @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/World;getCollidingBoundingBoxes(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/AxisAlignedBB;)Ljava/util/List;"),
            @At(
                value = "INVOKE",
                target = "Lcofh/asmhooks/HooksCore;getEntityCollisionBoxes(Lnet/minecraft/world/World;Lnet/minecraft/entity/Entity;Lnet/minecraft/util/AxisAlignedBB;)Ljava/util/List;",
                remap = false) },
        require = 0)
    private List<AxisAlignedBB> ipclassic$movementBoxes(World world, Entity mover, AxisAlignedBB area,
        Operation<List<AxisAlignedBB>> original) {
        return PortalCollision.merge(world, mover, area, original.call(world, mover, area));
    }

    @ModifyReturnValue(method = "isEntityInsideOpaqueBlock", at = @At("RETURN"), require = 0)
    private boolean ipclassic$insideWall(boolean inside) {
        return inside && !PortalCollision.behindEyes((Entity) (Object) this);
    }

    @ModifyExpressionValue(
        method = "func_145771_j",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/World;func_147461_a(Lnet/minecraft/util/AxisAlignedBB;)Ljava/util/List;"),
        require = 0)
    private List<AxisAlignedBB> ipclassic$pushBoxes(List<AxisAlignedBB> boxes) {
        return PortalCollision.pushBoxes((Entity) (Object) this, boxes);
    }

    @ModifyExpressionValue(
        method = "func_145771_j",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;func_147469_q(III)Z", ordinal = 0),
        require = 0)
    private boolean ipclassic$pushOrigin(boolean occupied, double x, double y, double z) {
        return occupied && !PortalCollision.backingCube(
            (Entity) (Object) this,
            MathHelper.floor_double(x),
            MathHelper.floor_double(y),
            MathHelper.floor_double(z));
    }

    @Override
    public void ipclassic$clearVanillaPortal() {
        // Preserve the vanilla cooldown for a later encounter with a real Nether portal.
        inPortal = false;
        portalCounter = 0;
    }
}
