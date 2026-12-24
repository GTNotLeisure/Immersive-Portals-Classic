package dev.immersiveportals.classic.mixins.early;

import net.minecraft.world.Explosion;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;

import dev.immersiveportals.classic.server.PortalBlast;

@Mixin(Explosion.class)
public abstract class MixinPortalBlastSound {

    @WrapWithCondition(
        method = "doExplosionB",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;playSoundEffect(DDDLjava/lang/String;FF)V"),
        require = 0)
    private boolean ipclassic$routeExplosion(World world, double x, double y, double z, String sound, float volume,
        float pitch) {
        return !((Object) this instanceof PortalBlast blast) || !blast.sendSound(world, x, y, z, sound, volume, pitch);
    }
}
