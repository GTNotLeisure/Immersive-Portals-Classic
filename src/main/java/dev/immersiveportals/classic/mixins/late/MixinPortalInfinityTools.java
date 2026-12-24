package dev.immersiveportals.classic.mixins.late;

import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;

import dev.immersiveportals.classic.api.PortalHarvest;
import dev.immersiveportals.classic.compat.AvaritiaTools;
import fox.spiteful.avaritia.items.tools.ItemAxeInfinity;
import fox.spiteful.avaritia.items.tools.ItemPickaxeInfinity;
import fox.spiteful.avaritia.items.tools.ItemShovelInfinity;

@Mixin(value = { ItemPickaxeInfinity.class, ItemShovelInfinity.class, ItemAxeInfinity.class }, remap = false)
public abstract class MixinPortalInfinityTools implements PortalHarvest {

    @Override
    public boolean onPortalStartBreak(ItemStack stack, PortalHarvest.Action action) {
        return stack.getItem() == (Object) this && AvaritiaTools.harvest(stack, action);
    }
}
