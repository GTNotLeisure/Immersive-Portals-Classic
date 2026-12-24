package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.item.EntityMinecartFurnace;
import net.minecraft.entity.player.EntityPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.server.PortalContainerSession;

@Mixin(EntityMinecartFurnace.class)
public abstract class MixinPortalFurnaceCartInteraction {

    @Unique
    private Vec3D ipclassic$projectedEye(EntityPlayer player) {
        var target = PortalContainerSession.currentTarget();
        if (target == null || target.player() != player || target.hit().entityHit != (Object) this) return null;
        return target.ray()
            .transform()
            .applyPoint(PortalRay.eye(player));
    }

    @ModifyExpressionValue(
        method = "interactFirst",
        at = @At(value = "FIELD", target = "Lnet/minecraft/entity/player/EntityPlayer;posX:D"))
    private double ipclassic$pushX(double original, EntityPlayer player) {
        var eye = ipclassic$projectedEye(player);
        return eye == null ? original : eye.x();
    }

    @ModifyExpressionValue(
        method = "interactFirst",
        at = @At(value = "FIELD", target = "Lnet/minecraft/entity/player/EntityPlayer;posZ:D"))
    private double ipclassic$pushZ(double original, EntityPlayer player) {
        var eye = ipclassic$projectedEye(player);
        return eye == null ? original : eye.z();
    }
}
