package dev.immersiveportals.classic.compat;

import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import com.gtnewhorizon.structurelib.item.ItemConstructableTrigger;
import com.gtnewhorizon.structurelib.item.ItemFrontRotationTool;
import com.jaquadro.minecraft.storagedrawers.item.ItemPersonalKey;
import com.jaquadro.minecraft.storagedrawers.item.ItemQuantifyKey;
import com.jaquadro.minecraft.storagedrawers.item.ItemShroudKey;
import com.jaquadro.minecraft.storagedrawers.item.ItemTape;
import com.jaquadro.minecraft.storagedrawers.item.ItemUpgradeLock;

import appeng.api.implementations.items.IAEWrench;
import appeng.api.implementations.items.IMemoryCard;
import buildcraft.api.tools.IToolWrench;
import cofh.api.item.IToolHammer;
import cpw.mods.fml.common.Optional;
import crazypants.enderio.api.tool.ITool;
import dev.immersiveportals.classic.api.PortalItemUse;
import dev.immersiveportals.classic.server.PortalInteraction.Target;
import ic2.core.item.tool.ItemToolCutter;
import ic2.core.item.tool.ItemToolPainter;
import ic2.core.item.tool.ItemToolWrench;
import ic2.core.item.tool.ItemTreetap;
import vazkii.botania.api.wand.IWandable;
import vazkii.botania.common.item.ItemTwigWand;
import vazkii.botania.common.item.ModItems;

public class ModToolCompat {

    private ModToolCompat() {}

    public static void register() {
        if (Mods.Botania.isVersion("1.13.44-GTNH")) registerBuckets();
    }

    @Optional.Method(modid = Mods.Id.BOTANIA)
    private static void registerBuckets() {
        if (ModItems.openBucket != null)
            PortalItemUse.register(ModItems.openBucket, (player, stack) -> PortalItemUse.Mode.COLLECT);
    }

    /*
     * Only dedicated tool actions take priority over an ordinary machine menu.
     */
    public static boolean isModTool(ItemStack stack) {
        return supports(null, stack);
    }

    /*
     * Classify the item before calling it. Only ask its active mode after the native first-use callback.
     */
    private static boolean supports(Target target, ItemStack stack) {
        if (stack == null || stack.getItem() == null) return false;
        Item item = stack.getItem();
        if (Mods.AppliedEnergistics.isModLoaded() && isAeTool(target, stack)) return true;
        if (Mods.EnderIO.isModLoaded() && isEnderTool(target, stack)) return true;
        if (Mods.Botania.isModLoaded() && isBotaniaTool(target, item)) return true;
        if (Mods.StorageDrawers.isModLoaded() && isDrawerKey(item)) return true;
        if (Mods.IndustrialCraft.isModLoaded() && isIc2Tool(item)) return true;
        if (Mods.StructureLib.isModLoaded() && isStructureLibTool(item)) return true;
        if (Mods.BuildCraftCore.isModLoaded() && isBuildCraftWrench(target, stack)) return true;
        if (Mods.CoFHCore.isModLoaded()) return isCofhHammer(target, stack);
        return Mods.ExtraUtilities.isVersion("1.2.12") && isBundledHammer(target, stack);
    }

    /**
     * Returns true if a remote tile block can safely be activated with the held tool
     * without requiring a client-side TileEntity GUI.
     */
    public static boolean canActivateBlock(Target target, Block block, ItemStack stack) {
        if (stack == null || block == null || target.block() != block) return false;
        /*
         * GT metatools share a wrench interface even when the selected tool is a file or saw.
         */
        if (GregTechTools.machine(block)) return GregTechTools.canActivate(target, block, stack);
        return supports(target, stack);
    }

    @Optional.Method(modid = Mods.Id.AE2)
    private static boolean isAeTool(Target target, ItemStack stack) {
        if (stack.getItem() instanceof IMemoryCard) return true;
        if (!(stack.getItem() instanceof IAEWrench wrench)) return false;
        if (target == null) return true;
        var hit = target.hit();
        return wrench.canWrench(stack, target.player(), hit.blockX, hit.blockY, hit.blockZ);
    }

    @Optional.Method(modid = Mods.Id.ENDER_IO)
    private static boolean isEnderTool(Target target, ItemStack stack) {
        if (!(stack.getItem() instanceof ITool tool)) return false;
        if (target == null) return true;
        var hit = target.hit();
        return tool.canUse(stack, target.player(), hit.blockX, hit.blockY, hit.blockZ);
    }

    @Optional.Method(modid = Mods.Id.BOTANIA)
    private static boolean isBotaniaTool(Target target, Item item) {
        return item instanceof ItemTwigWand
            && (target == null || target.block() instanceof IWandable || target.tile() instanceof IWandable);
    }

    @Optional.Method(modid = Mods.Id.STORAGE_DRAWERS)
    private static boolean isDrawerKey(Item item) {
        return item instanceof ItemUpgradeLock || item instanceof ItemPersonalKey
            || item instanceof ItemQuantifyKey
            || item instanceof ItemShroudKey
            || item instanceof ItemTape;
    }

    @Optional.Method(modid = Mods.Id.INDUSTRIAL_CRAFT)
    private static boolean isIc2Tool(Item item) {
        return item instanceof ItemToolWrench || item instanceof ItemToolCutter
            || item instanceof ItemToolPainter
            || item instanceof ItemTreetap;
    }

    @Optional.Method(modid = Mods.Id.STRUCTURE_LIB)
    private static boolean isStructureLibTool(Item item) {
        return item instanceof ItemConstructableTrigger || item instanceof ItemFrontRotationTool;
    }

    @Optional.Method(modid = Mods.Id.BUILD_CRAFT_CORE)
    private static boolean isBuildCraftWrench(Target target, ItemStack stack) {
        if (!(stack.getItem() instanceof IToolWrench wrench)) return false;
        if (target == null) return true;
        var hit = target.hit();
        return wrench.canWrench(target.player(), hit.blockX, hit.blockY, hit.blockZ);
    }

    @Optional.Method(modid = Mods.Id.COFH_CORE)
    private static boolean isCofhHammer(Target target, ItemStack stack) {
        if (!(stack.getItem() instanceof IToolHammer tool)) return false;
        if (target == null) return true;
        var hit = target.hit();
        return tool.isUsable(stack, target.player(), hit.blockX, hit.blockY, hit.blockZ);
    }

    // Extra Utilities 1.2.12 also supplies this API in packs without CoFH Core.
    @Optional.Method(modid = Mods.Id.EXTRA_UTILITIES)
    private static boolean isBundledHammer(Target target, ItemStack stack) {
        if (!(stack.getItem() instanceof IToolHammer tool)) return false;
        if (target == null) return true;
        var hit = target.hit();
        return tool.isUsable(stack, target.player(), hit.blockX, hit.blockY, hit.blockZ);
    }
}
