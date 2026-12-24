package dev.immersiveportals.classic.compat;

import java.util.function.Supplier;

import net.minecraft.client.Minecraft;

import com.hfstudio.guidenh.client.hotkey.OpenGuideHotkey;

import cpw.mods.fml.common.Optional;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;

@SideOnly(Side.CLIENT)
public class PortalTooltip {

    private PortalTooltip() {}

    /*
     * Keep tooltip events without synthesizing an inventory slot for the HUD.
     */
    public static <T> T overlay(Supplier<T> build) {
        return Minecraft.getMinecraft().currentScreen == null && Mods.GuideNH.isVersion("1.3.60") ? withoutHotkey(build)
            : build.get();
    }

    @Optional.Method(modid = Mods.Id.GUIDE_NH)
    private static <T> T withoutHotkey(Supplier<T> build) {
        return OpenGuideHotkey.withoutTooltipHints(build);
    }
}
