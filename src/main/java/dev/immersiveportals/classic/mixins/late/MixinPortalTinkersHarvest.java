package dev.immersiveportals.classic.mixins.late;

import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;

import dev.immersiveportals.classic.api.PortalHarvest;
import dev.immersiveportals.classic.compat.TinkersHarvest;
import tconstruct.library.tools.ToolCore;

@Mixin(value = ToolCore.class, remap = false)
public abstract class MixinPortalTinkersHarvest implements PortalHarvest {

    @Override
    public boolean onPortalStartBreak(ItemStack stack, PortalHarvest.Action action) {
        return stack.getItem() == (Object) this && TinkersHarvest.begin(stack, action);
    }
}
