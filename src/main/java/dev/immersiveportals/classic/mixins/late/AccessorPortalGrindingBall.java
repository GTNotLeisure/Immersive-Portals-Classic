package dev.immersiveportals.classic.mixins.late;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import crazypants.enderio.machine.crusher.IGrindingMultiplier;
import crazypants.enderio.machine.crusher.TileCrusher;

@Mixin(value = TileCrusher.class, remap = false)
public interface AccessorPortalGrindingBall {

    @Accessor("gb")
    IGrindingMultiplier ipclassic$ball();

    @Accessor("currGbUse")
    int ipclassic$used();

    @Accessor("currGbUse")
    void ipclassic$used(int value);

    @Accessor("maxGbUse")
    void ipclassic$duration(int value);
}
