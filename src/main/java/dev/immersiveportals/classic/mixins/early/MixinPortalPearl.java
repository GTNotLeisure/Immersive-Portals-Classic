package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityEnderPearl;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.travel.PortalPearls;

@Mixin(EntityEnderPearl.class)
public abstract class MixinPortalPearl {

    @Inject(method = "<init>(Lnet/minecraft/world/World;Lnet/minecraft/entity/EntityLivingBase;)V", at = @At("RETURN"))
    private void ipclassic$started(World world, EntityLivingBase owner, CallbackInfo callback) {
        if (!world.isRemote) PortalPearls.launched((EntityEnderPearl) (Object) this);
    }

    @Inject(method = "onImpact", at = @At("HEAD"), cancellable = true)
    private void ipclassic$remoteImpact(MovingObjectPosition hit, CallbackInfo callback) {
        if (PortalPearls.impact((EntityEnderPearl) (Object) this, hit)) callback.cancel();
    }
}
