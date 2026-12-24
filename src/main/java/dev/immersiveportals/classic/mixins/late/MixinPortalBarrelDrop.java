package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.Vec3;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;

import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.server.PortalInteraction;

@Pseudo
@Mixin(targets = "mcp.mobius.betterbarrels.Utils", remap = false)
public abstract class MixinPortalBarrelDrop {

    @ModifyExpressionValue(
        method = "dropItemInWorld",
        at = @At(value = "FIELD", target = "Lnet/minecraft/entity/player/EntityPlayer;rotationYaw:F", remap = true))
    private static float ipclassic$dropYaw(float yaw, TileEntity source, EntityPlayer player) {
        return PortalInteraction.activeRay(player, source) == null ? yaw
            : PortalInteraction.placementYaw(player, source.getWorldObj(), yaw);
    }

    @ModifyExpressionValue(
        method = "dropItemInWorld",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/util/Vec3;createVectorHelper(DDD)Lnet/minecraft/util/Vec3;",
            remap = true))
    private static Vec3 ipclassic$dropMotion(Vec3 motion, TileEntity source, EntityPlayer player) {
        var ray = PortalInteraction.activeRay(player, source);
        return ray == null ? motion
            : PortalRay.vector(
                ray.start()
                    .sub(ray.end())
                    .normalized());
    }
}
