package dev.immersiveportals.classic.mixins.late;

import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import ganymedes01.etfuturum.inventory.ContainerEnchantment;

@Mixin(value = ContainerEnchantment.class, remap = false)
public interface AccessorPortalEnchantment {

    @Accessor("world")
    World ipclassic$world();

    @Accessor("posX")
    int ipclassic$x();

    @Accessor("posY")
    int ipclassic$y();

    @Accessor("posZ")
    int ipclassic$z();
}
