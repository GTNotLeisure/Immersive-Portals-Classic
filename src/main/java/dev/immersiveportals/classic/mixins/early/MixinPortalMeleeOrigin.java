package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.DamageSource;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.server.PortalInteraction;
import dev.immersiveportals.classic.travel.PortalProjectiles;

@Mixin(EntityLivingBase.class)
public abstract class MixinPortalMeleeOrigin {

    @Unique
    private Vec3D ipclassic$impactOrigin(DamageSource source) {
        var victim = (Entity) (Object) this;
        var melee = PortalInteraction.meleeOrigin(victim, source);
        return melee == null ? PortalProjectiles.impactOrigin(victim, source) : melee;
    }

    @ModifyExpressionValue(
        method = "attackEntityFrom",
        at = @At(value = "FIELD", target = "Lnet/minecraft/entity/Entity;posX:D"),
        require = 0)
    private double ipclassic$attackerX(double original, DamageSource source) {
        var eye = ipclassic$impactOrigin(source);
        return eye == null ? original : eye.x();
    }

    @ModifyExpressionValue(
        method = "attackEntityFrom",
        at = @At(value = "FIELD", target = "Lnet/minecraft/entity/Entity;posZ:D"),
        require = 0)
    private double ipclassic$attackerZ(double original, DamageSource source) {
        var eye = ipclassic$impactOrigin(source);
        return eye == null ? original : eye.z();
    }
}
