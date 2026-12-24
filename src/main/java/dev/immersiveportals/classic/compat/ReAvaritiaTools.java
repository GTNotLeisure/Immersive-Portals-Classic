package dev.immersiveportals.classic.compat;

import net.minecraft.item.ItemStack;

import com.reavaritia.common.items.InfinityAxe;
import com.reavaritia.common.items.InfinityPickaxe;
import com.reavaritia.common.items.MatterCluster;
import com.reavaritia.utils.item.ToolHelper;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.api.PortalHarvest.Action;
import dev.immersiveportals.classic.api.PortalUseEvent;
import dev.immersiveportals.classic.compat.InfinityHarvest.Collector;

public class ReAvaritiaTools {

    private ReAvaritiaTools() {}

    private static class Drops {

        private static final Collector COLLECTOR = new Collector(
            ToolHelper.hammering,
            ToolHelper.hammerdrops,
            MatterCluster::makeReAvaritiaClusters);
    }

    @Optional.Method(modid = Mods.Id.REAVARITIA)
    public static void pickaxe(PortalUseEvent event) {
        InfinityHarvest.request(event, stack -> stack.getItem() instanceof InfinityPickaxe, "HammerMode");
    }

    @Optional.Method(modid = Mods.Id.REAVARITIA)
    public static boolean harvest(ItemStack stack, Action action) {
        if (stack.getItem() instanceof InfinityAxe axe) {
            if (action.additional() || !action.player()
                .isSneaking()) return false;
            var center = action.target();
            var log = center.world()
                .getBlock(center.x(), center.y(), center.z());
            return axe.isLog(log) && InfinityTimber.start(stack, action, 255, log, Drops.COLLECTOR);
        }
        boolean pickaxe = stack.getItem() instanceof InfinityPickaxe;
        String key = pickaxe ? "HammerMode" : "DestroyerMode";
        return InfinityHarvest.start(
            stack,
            action,
            pickaxe,
            material -> ToolHelper.isRightMaterial(material, ToolHelper.MATERIALS),
            item -> item.hasTagCompound() && item.getTagCompound()
                .getBoolean(key) ? 8 : 0,
            Drops.COLLECTOR);
    }
}
