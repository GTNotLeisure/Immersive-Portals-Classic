package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.MovingObjectPosition;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;

import dev.immersiveportals.classic.api.PortalProjectile;
import dev.immersiveportals.classic.travel.GravityTransition;
import dev.immersiveportals.classic.travel.PortalPickup;
import dev.immersiveportals.classic.travel.PortalProjectiles;
import tconstruct.library.entity.ProjectileBase;
import tconstruct.weaponry.entity.JavelinEntity;
import tconstruct.weaponry.entity.ShurikenEntity;

@Mixin(value = ProjectileBase.class, remap = false)
public abstract class MixinPortalTinkersProjectile implements PortalProjectile {

    @Override
    public boolean ipclassic$hitsEntities(boolean client) {
        return !((ProjectileBase) (Object) this).defused;
    }

    @Override
    public boolean ipclassic$restoreFlight(Entity source) {
        if (!(source instanceof ProjectileBase shot) || shot.returnStack == null
            || shot.returnStack.getItem() == null
            || shot.returnStack.stackSize <= 0) return false;
        var moved = (ProjectileBase) (Object) this;
        moved.defused = shot.defused;
        moved.bounceOnNoDamage = shot.bounceOnNoDamage;
        moved.returnStack = shot.returnStack.copy();
        if (shot instanceof ShurikenEntity disc && moved instanceof ShurikenEntity copy) {
            copy.spin = disc.spin;
            copy.rollAngle = disc.rollAngle;
        } else if (shot instanceof JavelinEntity spear && moved instanceof JavelinEntity copy) copy.roll = spear.roll;
        return true;
    }

    @Override
    public boolean ipclassic$matchesFlight(Entity source) {
        if (!(source instanceof ProjectileBase shot)) return false;
        var moved = (ProjectileBase) (Object) this;
        var before = shot.returnStack;
        var after = moved.returnStack;
        if (before == null || after == null
            || before == after
            || before.stackSize <= 0
            || before.stackTagCompound != null && before.stackTagCompound == after.stackTagCompound
            || !ItemStack.areItemStacksEqual(before, after)
            || moved.defused != shot.defused
            || moved.bounceOnNoDamage != shot.bounceOnNoDamage) return false;
        if (shot instanceof ShurikenEntity disc && moved instanceof ShurikenEntity copy)
            return copy.spin == disc.spin && copy.rollAngle == disc.rollAngle;
        return !(shot instanceof JavelinEntity spear && moved instanceof JavelinEntity copy) || copy.roll == spear.roll;
    }

    @Inject(
        method = "updateInAir",
        at = @At(
            value = "INVOKE_ASSIGN",
            remap = true,
            target = "Lnet/minecraft/world/World;func_147447_a(Lnet/minecraft/util/Vec3;Lnet/minecraft/util/Vec3;ZZZ)Lnet/minecraft/util/MovingObjectPosition;"),
        cancellable = true)
    private void ipclassic$beforeImpact(CallbackInfo callback, @Local(ordinal = 0) MovingObjectPosition terrain) {
        if (PortalProjectiles.defer((Entity) (Object) this, terrain)) callback.cancel();
    }

    @Inject(method = { "onCollideWithPlayer", "func_70100_b_" }, at = @At("HEAD"), cancellable = true)
    private void ipclassic$beforePickup(EntityPlayer player, CallbackInfo callback) {
        if (!PortalPickup.enter((Entity) (Object) this, player)) callback.cancel();
    }

    @ModifyExpressionValue(
        method = "updateInAir",
        at = @At(value = "INVOKE", target = "Ltconstruct/library/entity/ProjectileBase;getGravity()D"))
    private double ipclassic$gravity(double gravity) {
        var shot = (Entity) (Object) this;
        if (!(shot instanceof GravityTransition.Carrier carrier) || carrier.ipclassic$getGravity() == null)
            return gravity;
        return shot.motionY - GravityTransition.redirect(shot, shot.motionY - gravity, carrier);
    }
}
