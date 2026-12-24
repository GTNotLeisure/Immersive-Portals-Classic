package dev.immersiveportals.classic.item;

import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;

import dev.immersiveportals.classic.api.PortalTool;

public abstract class PortalToolItem extends Item implements PortalTool {

    protected PortalToolItem() {
        setCreativeTab(PortalCreativeTab.INSTANCE);
        setMaxStackSize(1);
    }

    @Override
    public CreativeTabs[] getCreativeTabs() {
        return new CreativeTabs[] { PortalCreativeTab.INSTANCE, CreativeTabs.tabTools };
    }
}
