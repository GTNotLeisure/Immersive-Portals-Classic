package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.projectile.EntityPotion;
import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(EntityPotion.class)
public interface AccessorPortalPotion {

    @Accessor("potionDamage")
    public ItemStack ipclassic$getPotion();
}
