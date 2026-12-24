package dev.immersiveportals.classic.mixins.late;

import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.travel.PortalProjectiles;
import vazkii.botania.common.entity.EntityFallingStar;

@Mixin(value = EntityFallingStar.class, remap = false)
public abstract class MixinPortalFallingStar {

    @Inject(
        method = { "onUpdate", "func_70071_h_" },
        at = @At(
            value = "INVOKE",
            target = "Lvazkii/botania/common/entity/EntityFallingStar;getThrower()Lnet/minecraft/entity/EntityLivingBase;"),
        cancellable = true,
        require = 0)
    private void ipclassic$deferAreaHit(CallbackInfo callback) {
        var shot = (Entity) (Object) this;
        if (!shot.worldObj.isRemote && shot instanceof PortalProjectiles.Deferred state
            && state.ipclassic$getImpact() != null) callback.cancel();
    }
}
