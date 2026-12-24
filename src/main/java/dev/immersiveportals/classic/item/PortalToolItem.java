package dev.immersiveportals.classic.item;

import java.util.List;

import net.minecraft.client.gui.GuiScreen;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.util.EnumChatFormatting;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalTool;
import dev.immersiveportals.classic.editor.EditorStyle;

public abstract class PortalToolItem extends Item implements PortalTool {

    protected PortalToolItem() {
        setCreativeTab(PortalCreativeTab.INSTANCE);
        setMaxStackSize(1);
    }

    @SideOnly(Side.CLIENT)
    protected static boolean showControls(List<String> lines) {
        if (GuiScreen.isShiftKeyDown()) return true;
        lines.add(EnumChatFormatting.YELLOW + EditorStyle.text("tool.more"));
        return false;
    }

    @SideOnly(Side.CLIENT)
    protected static void controls(List<String> lines, String... keys) {
        for (String key : keys) lines.add(EnumChatFormatting.GRAY + EditorStyle.text(key));
    }

    @Override
    public CreativeTabs[] getCreativeTabs() {
        return new CreativeTabs[] { PortalCreativeTab.INSTANCE, CreativeTabs.tabTools };
    }
}
