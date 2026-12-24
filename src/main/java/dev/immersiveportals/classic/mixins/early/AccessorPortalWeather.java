package dev.immersiveportals.classic.mixins.early;

import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(World.class)
public interface AccessorPortalWeather {

    @Accessor("thunderingStrength")
    float ipclassic$thunderStrength();
}
