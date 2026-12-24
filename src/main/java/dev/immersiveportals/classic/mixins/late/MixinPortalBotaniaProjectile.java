package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.MovingObjectPosition;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.api.PortalProjectile;
import dev.immersiveportals.classic.travel.GravityTransition;
import dev.immersiveportals.classic.travel.PortalProjectiles;
import vazkii.botania.common.entity.EntityThrowableCopy;

@Mixin(value = EntityThrowableCopy.class, remap = false)
public abstract class MixinPortalBotaniaProjectile
    implements PortalProjectile.Thrown, PortalProjectiles.Deferred, GravityTransition.Carrier {

    @Shadow
    private EntityLivingBase thrower;

    @Shadow
    private String throwerName;

    @Shadow
    private int ticksInAir;

    @Shadow
    protected boolean inGround;

    @Shadow
    public int throwableShake;

    @Unique
    private PortalProjectiles.Impact ipclassic$impact;

    @Unique
    private GravityTransition ipclassic$gravity;

    @Override
    public Entity ipclassic$getShooter() {
        return ((EntityThrowableCopy) (Object) this).getThrower();
    }

    @Override
    public void ipclassic$setShooter(Entity owner) {
        thrower = (EntityLivingBase) owner;
        throwerName = owner instanceof EntityPlayer player ? player.getCommandSenderName() : null;
    }

    @Override
    public boolean ipclassic$isEmbedded() {
        return inGround;
    }

    @Override
    public int ipclassic$getFlightTime() {
        return ticksInAir;
    }

    @Override
    public boolean ipclassic$hitsEntities(boolean client) {
        return !client;
    }

    @Override
    public boolean ipclassic$restoreFlight(Entity source) {
        if (!(source instanceof EntityThrowableCopy shot) || !(source instanceof PortalProjectile.Thrown thrown))
            return false;
        ticksInAir = thrown.ipclassic$getFlightTime();
        throwableShake = shot.throwableShake;
        return true;
    }

    @Override
    public boolean ipclassic$matchesFlight(Entity source) {
        return source instanceof EntityThrowableCopy shot && throwableShake == shot.throwableShake;
    }

    @Override
    public PortalProjectiles.Impact ipclassic$getImpact() {
        return ipclassic$impact;
    }

    @Override
    public void ipclassic$setImpact(PortalProjectiles.Impact impact) {
        ipclassic$impact = impact;
    }

    @Override
    public GravityTransition ipclassic$getGravity() {
        return ipclassic$gravity;
    }

    @Override
    public void ipclassic$setGravity(GravityTransition gravity) {
        ipclassic$gravity = gravity;
    }

    @Inject(
        method = { "onUpdate", "func_70071_h_" },
        at = @At(
            value = "INVOKE_ASSIGN",
            remap = true,
            target = "Lnet/minecraft/world/World;rayTraceBlocks(Lnet/minecraft/util/Vec3;Lnet/minecraft/util/Vec3;)Lnet/minecraft/util/MovingObjectPosition;"),
        cancellable = true)
    private void ipclassic$beforeImpact(CallbackInfo callback, @Local(ordinal = 0) MovingObjectPosition terrain) {
        if (PortalProjectiles.defer((Entity) (Object) this, terrain)) callback.cancel();
    }

    @WrapOperation(
        method = { "onUpdate", "func_70071_h_" },
        slice = @Slice(
            from = @At(
                value = "INVOKE",
                target = "Lvazkii/botania/common/entity/EntityThrowableCopy;getGravityVelocity()F")),
        at = {
            @At(
                value = "FIELD",
                target = "Lvazkii/botania/common/entity/EntityThrowableCopy;motionY:D",
                opcode = Opcodes.PUTFIELD,
                ordinal = 1),
            @At(
                value = "FIELD",
                target = "Lvazkii/botania/common/entity/EntityThrowableCopy;field_70181_x:D",
                opcode = Opcodes.PUTFIELD,
                ordinal = 1) },
        require = 0)
    private void ipclassic$gravity(EntityThrowableCopy shot, double next, Operation<Void> original) {
        original.call(shot, ipclassic$gravity == null ? next : GravityTransition.redirect(shot, next, this));
    }
}
