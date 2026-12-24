package dev.immersiveportals.classic.item;

import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.init.Items;
import net.minecraft.item.Item;

import cpw.mods.fml.common.registry.GameRegistry;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.ImmersivePortals;

public class PortalCreativeTab extends CreativeTabs {

    public static final PortalCreativeTab INSTANCE = new PortalCreativeTab();

    private PortalCreativeTab() {
        super(ImmersivePortals.MOD_ID);
    }

    @Override
    @SideOnly(Side.CLIENT)
    public Item getTabIconItem() {
        var tuner = GameRegistry.findItem(ImmersivePortals.MOD_ID, "portal_tuner");
        return tuner == null ? Items.ender_eye : tuner;
    }
}
