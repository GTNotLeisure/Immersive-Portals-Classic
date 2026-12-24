package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.science.gtnl.common.entity.EntityPortalGunPortal;
import com.science.gtnl.common.portalgun.PortalGunPlacement;

import dev.immersiveportals.classic.compat.GtnlPortals;
import dev.immersiveportals.classic.compat.LivePortalLinks;

@Mixin(value = EntityPortalGunPortal.class, remap = false)
public abstract class MixinPortalGtnlEntity implements GtnlPortals.NativePortal {

    @Shadow
    private PortalGunPlacement link;

    @Shadow
    private boolean canTeleport(Entity entity, int tick) {
        throw new AssertionError();
    }

    @Shadow
    private void markPassed() {
        throw new AssertionError();
    }

    @Override
    public boolean ipclassic$linksTo(Entity other) {
        return GtnlPortals.matches(link, other);
    }

    @Override
    public boolean ipclassic$canTeleport(Entity traveler, int tick) {
        return canTeleport(traveler, tick);
    }

    @Override
    public void ipclassic$markPassed() {
        markPassed();
    }

    @Inject(
        method = "onUpdate()V",
        at = @At(
            value = "INVOKE",
            target = "Lcom/science/gtnl/common/entity/EntityPortalGunPortal;trackVelocities(I)V",
            remap = false),
        cancellable = true,
        remap = true)
    private void ipclassic$syncGtnlPortal(CallbackInfo ci) {
        if (GtnlPortals.sync((EntityPortalGunPortal) (Object) this, link)) ci.cancel();
    }

    @Inject(method = "close", at = @At("TAIL"))
    private void ipclassic$syncGtnlClose(CallbackInfo ci) {
        GtnlPortals.sync((EntityPortalGunPortal) (Object) this, link);
    }

    @Inject(method = "setDead()V", at = @At("HEAD"), remap = true)
    private void ipclassic$removeGtnlPortal(CallbackInfo ci) {
        var portal = (EntityPortalGunPortal) (Object) this;
        if (portal.worldObj != null && !portal.worldObj.isRemote) LivePortalLinks.remove(portal);
    }
}
