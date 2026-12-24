package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.particle.EntityFX;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.client.render.SceneEffects;

@Mixin(EntityFX.class)
public abstract class MixinPortalParticleWorld {

    @Inject(method = "<init>(Lnet/minecraft/world/World;DDD)V", at = @At("RETURN"))
    private void ipclassic$particleWorld(World world, double x, double y, double z, CallbackInfo ci) {
        if (SceneEffects.target() == null) return;
        var particle = (EntityFX) (Object) this;
        SceneEffects.attach(particle);
        /*
         * Initialize once. Subclasses can then supply their own trail origin without addEffect overwriting it.
         */
        particle.prevPosX = particle.posX;
        particle.prevPosY = particle.posY;
        particle.prevPosZ = particle.posZ;
    }
}
