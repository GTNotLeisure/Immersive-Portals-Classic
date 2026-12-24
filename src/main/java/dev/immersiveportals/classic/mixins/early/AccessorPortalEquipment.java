package dev.immersiveportals.classic.mixins.early;

import net.minecraft.entity.EntityLiving;
import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(EntityLiving.class)
public interface AccessorPortalEquipment {

    @Accessor("equipment")
    public ItemStack[] ipclassic$equipment();
}
