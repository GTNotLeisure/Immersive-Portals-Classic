package dev.immersiveportals.classic.mixins.late;

import net.minecraft.item.ItemStack;

import org.spongepowered.asm.mixin.Mixin;

import com.reavaritia.common.items.InfinityAxe;
import com.reavaritia.common.items.InfinityPickaxe;
import com.reavaritia.common.items.InfinityShovel;

import dev.immersiveportals.classic.api.PortalHarvest;
import dev.immersiveportals.classic.compat.ReAvaritiaTools;

@Mixin(value = { InfinityPickaxe.class, InfinityShovel.class, InfinityAxe.class }, remap = false)
public abstract class MixinPortalGtnlTools implements PortalHarvest {

    @Override
    public boolean onPortalStartBreak(ItemStack stack, PortalHarvest.Action action) {
        return stack.getItem() == (Object) this && ReAvaritiaTools.harvest(stack, action);
    }
}
