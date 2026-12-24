package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.projectile.EntityThrowable;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(EntityThrowable.class)
public interface MixinPortalThrowable {

    @Accessor("inGround")
    public boolean ipclassic$isEmbedded();

    @Accessor("ticksInAir")
    public int ipclassic$getFlightTime();

    @Accessor("ticksInAir")
    public void ipclassic$setFlightTime(int ticks);

    @Accessor("thrower")
    public void ipclassic$setThrower(EntityLivingBase thrower);
}
