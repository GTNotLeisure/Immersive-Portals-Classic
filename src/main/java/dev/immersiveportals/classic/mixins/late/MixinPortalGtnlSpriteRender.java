package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.science.gtnl.client.portalgun.PortalGunPortalFx.Pose;
import com.science.gtnl.common.entity.EntityPortalGunPortal;
import com.science.gtnl.common.render.entity.PortalGunSpriteRender;
import com.science.gtnl.utils.enums.PortalGunPortalEffect;

import dev.immersiveportals.classic.compat.GtnlPortals;

@Mixin(value = PortalGunSpriteRender.class, remap = false)
public abstract class MixinPortalGtnlSpriteRender {

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private static void ipclassic$drawSwirlRim(EntityPortalGunPortal portal, PortalGunPortalEffect effect, double x,
        double y, double z, float partialTicks, float close, Pose pose, CallbackInfo ci) {
        if (GtnlPortals.drawSpriteRim(portal, effect, x, y, z, partialTicks, close, pose)) {
            ci.cancel();
        }
    }
}
