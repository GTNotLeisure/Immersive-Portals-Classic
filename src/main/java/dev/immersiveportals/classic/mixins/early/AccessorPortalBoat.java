package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.item.EntityBoat;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(EntityBoat.class)
public interface AccessorPortalBoat {

    @Accessor("speedMultiplier")
    public double ipclassic$getSpeedMultiplier();

    @Accessor("speedMultiplier")
    public void ipclassic$setSpeedMultiplier(double value);

    @Accessor("boatPosRotationIncrements")
    public void ipclassic$setBoatIncrements(int ticks);
}
