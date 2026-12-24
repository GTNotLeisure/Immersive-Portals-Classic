package dev.immersiveportals.classic.compat;

import net.minecraft.block.Block;
import net.minecraft.item.ItemStack;
import net.minecraftforge.common.util.ForgeDirection;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.server.PortalInteraction.Target;
import gregtech.api.GregTechAPI;
import gregtech.api.covers.CoverRegistry;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.BaseMetaPipeEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.util.GTUtility;

public class GregTechTools {

    private GregTechTools() {}

    public static boolean machine(Block block) {
        return block != null && Mods.gtMachines() && Registered.machine(block);
    }

    public static boolean canActivate(Target target, Block block, ItemStack stack) {
        if (stack == null || stack.stackSize != 1
            || stack.getItem() == null
            || target.block() != block
            || !machine(block)) return false;
        return Registered.manual(target, stack);
    }

    private static class Registered {

        @Optional.Method(modid = Mods.Id.GREG_TECH)
        private static boolean machine(Block block) {
            return block == GregTechAPI.sBlockMachines;
        }

        @Optional.Method(modid = Mods.Id.GREG_TECH)
        private static boolean manual(Target target, ItemStack stack) {
            if (!(target.tile() instanceof IGregTechTileEntity host) || !host.canAccessData()
                || host.getMetaTileID() <= 0) return false;
            boolean pipe = host instanceof BaseMetaPipeEntity;
            if (!pipe && (!(host instanceof BaseMetaTileEntity machine) || machine.privateAccess()
                || machine.getFrontFacing() == ForgeDirection.UNKNOWN)) return false;
            var part = host.getMetaTileEntity();
            if (part == null || part.getBaseMetaTileEntity() != host) return false;
            var hit = target.hit();
            var side = ForgeDirection.getOrientation(hit.sideHit);
            if (side == ForgeDirection.UNKNOWN || host.hasCoverAtSide(side)) return false;
            /*
             * GT chooses a second face for edge and corner clicks. A cover there can open its own menu.
             */
            var adjacent = GTUtility.determineWrenchingSide(
                side,
                (float) (hit.hitVec.xCoord - hit.blockX),
                (float) (hit.hitVec.yCoord - hit.blockY),
                (float) (hit.hitVec.zCoord - hit.blockZ));
            var player = target.player();
            return !host.hasCoverAtSide(adjacent) && registered(stack, player.isSneaking(), pipe)
                && host.isUseableByPlayer(player);
        }

        @Optional.Method(modid = Mods.Id.GREG_TECH)
        private static boolean registered(ItemStack stack, boolean sneaking, boolean pipe) {
            if (sneaking && CoverRegistry.isCover(stack)) return false;
            return GTUtility.isStackInList(stack, GregTechAPI.sWrenchList)
                || GTUtility.isStackInList(stack, GregTechAPI.sScrewdriverList)
                || GTUtility.isStackInList(stack, GregTechAPI.sHardHammerList)
                || !pipe && Mods.GregTech.atLeast("5.09.52.419")
                    && GTUtility.isStackInList(stack, GregTechAPI.sJackhammerList)
                || !sneaking && Mods.GregTech.atLeast("5.09.51.306") && softMallet(stack)
                || GTUtility.isStackInList(stack, GregTechAPI.sSolderingToolList)
                || GTUtility.isStackInList(stack, GregTechAPI.sWireCutterList);
        }

        @Optional.Method(modid = Mods.Id.GREG_TECH)
        private static boolean softMallet(ItemStack stack) {
            return GTUtility.isStackInList(stack, GregTechAPI.sSoftMalletList);
        }
    }
}
