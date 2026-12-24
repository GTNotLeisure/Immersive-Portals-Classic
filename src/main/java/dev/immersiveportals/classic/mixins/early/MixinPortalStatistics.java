package dev.immersiveportals.classic.mixins.early;

import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.achievement.GuiAchievements;
import net.minecraft.client.gui.achievement.GuiStats;
import net.minecraft.stats.StatFileWriter;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.immersiveportals.classic.client.PortalTravelGui.PersistentScreen;

@Mixin({ GuiStats.class, GuiAchievements.class })
public abstract class MixinPortalStatistics implements PersistentScreen {

    @Unique
    private StatFileWriter ipclassic$menuStats;

    @Inject(
        method = "<init>(Lnet/minecraft/client/gui/GuiScreen;Lnet/minecraft/stats/StatFileWriter;)V",
        at = @At("RETURN"),
        require = 0)
    private void ipclassic$rememberMenu(GuiScreen parent, StatFileWriter stats, CallbackInfo ci) {
        if (parent != null && parent.getClass() == GuiIngameMenu.class) ipclassic$menuStats = stats;
    }

    @Override
    public boolean ipclassic$keepScreen(EntityClientPlayerMP player) {
        var type = ((Object) this).getClass();
        return ipclassic$menuStats != null && ipclassic$menuStats == player.getStatFileWriter()
            && (type == GuiStats.class || type == GuiAchievements.class);
    }
}
