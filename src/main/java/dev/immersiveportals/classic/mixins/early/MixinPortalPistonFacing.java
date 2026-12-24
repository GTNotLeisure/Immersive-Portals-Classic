package dev.immersiveportals.classic.mixins.early;

import net.minecraft.block.BlockPistonBase;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.server.PortalInteraction;

@Mixin(BlockPistonBase.class)
public abstract class MixinPortalPistonFacing {

    @Unique
    private static Vec3D ipclassic$eye(World world, EntityLivingBase placer) {
        var ray = PortalInteraction.activeRay(placer, world);
        return ray != null && placer instanceof EntityPlayer player ? ray.transform()
            .applyPoint(PortalRay.eye(player)) : null;
    }

    @ModifyExpressionValue(
        method = "determineOrientation",
        at = @At(value = "FIELD", target = "Lnet/minecraft/entity/EntityLivingBase;posX:D"))
    private static double ipclassic$posX(double position, World world, int x, int y, int z, EntityLivingBase placer) {
        var eye = ipclassic$eye(world, placer);
        return eye == null ? position : eye.x();
    }

    @ModifyExpressionValue(
        method = "determineOrientation",
        at = @At(value = "FIELD", target = "Lnet/minecraft/entity/EntityLivingBase;posY:D"))
    private static double ipclassic$posY(double position, World world, int x, int y, int z, EntityLivingBase placer) {
        var eye = ipclassic$eye(world, placer);
        return eye == null ? position : eye.y() - placer.getEyeHeight();
    }

    @ModifyExpressionValue(
        method = "determineOrientation",
        at = @At(value = "FIELD", target = "Lnet/minecraft/entity/EntityLivingBase;posZ:D"))
    private static double ipclassic$posZ(double position, World world, int x, int y, int z, EntityLivingBase placer) {
        var eye = ipclassic$eye(world, placer);
        return eye == null ? position : eye.z();
    }

    @ModifyExpressionValue(
        method = "determineOrientation",
        at = @At(value = "FIELD", target = "Lnet/minecraft/entity/EntityLivingBase;rotationYaw:F"))
    private static float ipclassic$placementYaw(float yaw, World world, int x, int y, int z, EntityLivingBase placer) {
        return PortalInteraction.placementYaw(placer, world, yaw);
    }
}
