package dev.immersiveportals.classic.mixins.late;

import org.lwjgl.opengl.GL11;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.science.gtnl.client.portalgun.PortalGunPortalFx.Pose;
import com.science.gtnl.common.entity.EntityPortalGunPortal;
import com.science.gtnl.common.render.entity.PortalGunPortalRender;
import com.science.gtnl.common.render.entity.PortalGunVortexRender;
import com.science.gtnl.utils.enums.PortalGunPortalEffect;

import dev.immersiveportals.classic.compat.GtnlPortals;

@Mixin(value = PortalGunVortexRender.class, remap = false)
public abstract class MixinPortalGtnlVortexRender {

    @Unique
    private static boolean ipclassic$hideInterior;

    @Unique
    private static double ipclassic$zNudge;

    @Inject(method = "render", at = @At("HEAD"))
    private static void ipclassic$beginVortexRender(EntityPortalGunPortal portal, PortalGunPortalEffect effect,
        double x, double y, double z, float partialTicks, float close, Pose pose, CallbackInfo ci) {
        ipclassic$hideInterior = GtnlPortals.hideInterior(portal);
        ipclassic$zNudge = ipclassic$hideInterior ? GtnlPortals.cameraSign(portal, x, y, z) * 0.006 : 0.0;
    }

    @Redirect(
        method = "render",
        at = @At(
            value = "INVOKE",
            target = "Lcom/science/gtnl/common/render/entity/PortalGunPortalRender;quad(DDDDDDF)V"))
    private static void ipclassic$skipVortexInterior(double halfWidth, double halfHeight, double left, double right,
        double top, double bottom, float alpha) {
        if (!ipclassic$hideInterior) {
            PortalGunPortalRender.quad(halfWidth, halfHeight, left, right, top, bottom, alpha);
        }
    }

    @Inject(
        method = "render",
        at = @At(
            value = "INVOKE",
            target = "Lcom/science/gtnl/common/render/entity/PortalGunVortexRender;drawRim(FF)V"))
    private static void ipclassic$nudgeVortexRim(EntityPortalGunPortal portal, PortalGunPortalEffect effect, double x,
        double y, double z, float partialTicks, float close, Pose pose, CallbackInfo ci) {
        if (ipclassic$hideInterior) {
            GL11.glTranslated(0, 0, ipclassic$zNudge);
        }
    }
}
