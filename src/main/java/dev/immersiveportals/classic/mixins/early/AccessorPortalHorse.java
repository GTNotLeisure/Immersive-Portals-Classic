package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.passive.EntityHorse;
import net.minecraft.inventory.AnimalChest;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(EntityHorse.class)
public interface AccessorPortalHorse {

    @Accessor("horseChest")
    public AnimalChest ipclassic$horseChest();
}
