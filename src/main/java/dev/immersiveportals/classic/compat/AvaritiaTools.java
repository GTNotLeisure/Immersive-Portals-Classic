package dev.immersiveportals.classic.compat;

import net.minecraft.item.ItemStack;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.api.PortalHarvest.Action;
import dev.immersiveportals.classic.compat.InfinityHarvest.Collector;
import fox.spiteful.avaritia.compat.draconicevolution.InfinityToolRuntimeHelpers;
import fox.spiteful.avaritia.items.ItemMatterCluster;
import fox.spiteful.avaritia.items.tools.ItemAxeInfinity;
import fox.spiteful.avaritia.items.tools.ItemPickaxeInfinity;
import fox.spiteful.avaritia.items.tools.ToolHelper;

public class AvaritiaTools {

    private AvaritiaTools() {}

    private static class Drops {

        private static final Collector COLLECTOR = new Collector(
            ToolHelper.hammering,
            ToolHelper.hammerdrops,
            ItemMatterCluster::makeClusters);
    }

    @Optional.Method(modid = Mods.Id.AVARITIA)
    public static boolean harvest(ItemStack stack, Action action) {
        if (stack.getItem() instanceof ItemAxeInfinity) {
            if (action.additional() || action.player()
                .isSneaking() || !InfinityToolRuntimeHelpers.isAxeVeinEnabled(stack)) return false;
            int range = InfinityToolRuntimeHelpers.getAxeCleaveRange(stack);
            if (range < 1 || range > 24) return false;
            return InfinityTimber.start(stack, action, range * 2 + 6, null, Drops.COLLECTOR);
        }
        return InfinityHarvest.start(
            stack,
            action,
            stack.getItem() instanceof ItemPickaxeInfinity,
            material -> ToolHelper.isRightMaterial(material, ItemPickaxeInfinity.MATERIALS),
            AvaritiaTools::radius,
            Drops.COLLECTOR);
    }

    @Optional.Method(modid = Mods.Id.AVARITIA)
    private static int radius(ItemStack stack) {
        if (!stack.hasTagCompound()) return 0;
        var tag = stack.getTagCompound();
        if (stack.getItem() instanceof ItemPickaxeInfinity) {
            return tag.getBoolean("hammer") && InfinityToolRuntimeHelpers.isPickaxeHammerEnabled(stack)
                ? InfinityToolRuntimeHelpers.getPickaxeHammerRange(stack)
                : 0;
        }
        return tag.getBoolean("destroyer") && InfinityToolRuntimeHelpers.isShovelDestroyerEnabled(stack)
            ? InfinityToolRuntimeHelpers.getShovelDestroyerRange(stack)
            : 0;
    }
}
