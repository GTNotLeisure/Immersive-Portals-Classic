package dev.immersiveportals.classic.mixins.late;

import net.minecraft.block.material.Material;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import tconstruct.items.tools.Scythe;

@Mixin(value = Scythe.class, remap = false)
public interface MixinPortalTinkersScythe {

    @Invoker("getEffectiveMaterials")
    Material[] ipclassic$scytheMaterials();
}
