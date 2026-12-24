package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.projectile.EntityArrow;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(EntityArrow.class)
public interface MixinPortalArrow {

    @Accessor("inGround")
    public boolean ipclassic$isEmbedded();

    @Accessor("inGround")
    public void ipclassic$setEmbedded(boolean embedded);

    @Accessor("ticksInAir")
    public int ipclassic$getFlightTime();

    @Accessor("ticksInAir")
    public void ipclassic$setFlightTime(int ticks);

    @Accessor("knockbackStrength")
    public int ipclassic$getKnockback();
}
