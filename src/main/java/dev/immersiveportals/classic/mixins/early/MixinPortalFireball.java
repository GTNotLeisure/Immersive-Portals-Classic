package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.projectile.EntityFireball;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(EntityFireball.class)
public interface MixinPortalFireball {

    @Accessor("inGround")
    public boolean ipclassic$isEmbedded();

    @Accessor("ticksInAir")
    public int ipclassic$getFlightTime();

    @Accessor("ticksInAir")
    public void ipclassic$setFlightTime(int ticks);
}
