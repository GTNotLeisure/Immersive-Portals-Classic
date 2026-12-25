package dev.immersiveportals.classic.compat;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.inventory.IInventory;
import net.minecraft.tileentity.TileEntityBrewingStand;
import net.minecraft.tileentity.TileEntityFurnace;
import net.minecraftforge.common.util.ForgeDirection;

import appeng.api.config.SecurityPermissions;
import appeng.api.networking.IGridHost;
import appeng.api.networking.energy.IAEPowerStorage;
import appeng.api.networking.security.ISecurityGrid;
import cofh.api.energy.IEnergyProvider;
import cofh.api.energy.IEnergyReceiver;
import cpw.mods.fml.common.Optional;
import crazypants.enderio.machine.AbstractPoweredTaskEntity;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.net.InspectReply.Energy;
import dev.immersiveportals.classic.net.InspectReply.Status;
import dev.immersiveportals.classic.server.PortalContainerSession;
import dev.immersiveportals.classic.server.PortalInteraction.Target;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import ic2.api.tile.IEnergyStorage;

public class MachineInspection {

    private static final Set<Class<?>> WARNED = ConcurrentHashMap.newKeySet();

    private MachineInspection() {}

    public static Status read(Target target) {
        var tile = target.tile();
        var player = target.player();
        if (tile == null || tile.isInvalid()
            || tile.getWorldObj() != target.world()
            || !target.atBlock(tile.xCoord, tile.yCoord, tile.zCoord)
            || !Protection.allowUse(player, target.world(), tile.xCoord, tile.yCoord, tile.zCoord)
            || !Protection.allowItem(player, target.world(), tile.xCoord, tile.zCoord)) return null;
        try {
            if (MachineMenus.available(tile)) return gregTech(target);
            if (tile.getClass() == TileEntityFurnace.class && usable(target)) {
                int ticks = ((TileEntityFurnace) tile).furnaceCookTime;
                return ticks > 0 ? Status.of(Energy.NONE, 0, 0, ticks / 200.0) : null;
            }
            if (tile instanceof TileEntityBrewingStand stand
                && (tile.getClass() == TileEntityBrewingStand.class || Mods.etFuturumBlocks() && brewing(stand))
                && usable(target)) {
                int left = stand.getBrewTime();
                return left > 0 ? Status.of(Energy.NONE, 0, 0, (400 - left) / 400.0) : null;
            }
            if (Mods.enderMenus()) {
                var status = Ender.read(target);
                if (status != null) return status;
            }
            if (Mods.aeSupported()) {
                var status = Me.read(target);
                if (status != null) return status;
            }
            if (Mods.IndustrialCraft.isModLoaded()) {
                var status = Ic2.read(target);
                if (status != null) return status;
            }
            return Mods.CoFHCore.isModLoaded() ? Cofh.read(target) : null;
        } catch (RuntimeException | LinkageError failure) {
            if (WARNED.add(tile.getClass())) {
                ImmersivePortals.LOG.warn(
                    "Unable to read a portal gauge for {}",
                    tile.getClass()
                        .getName(),
                    failure);
            }
            return null;
        }
    }

    @Optional.Method(modid = Mods.Id.GREG_TECH)
    private static Status gregTech(Target target) {
        var host = (BaseMetaTileEntity) target.tile();
        if (!target.player()
            .getUniqueID()
            .equals(host.getOwnerUuid()) || !usable(target)) return null;
        int total = host.getMaxProgress();
        return Status.of(
            Energy.EU,
            host.getStoredEU(),
            host.getEUCapacity(),
            total > 0 ? (double) host.getProgress() / total : -1);
    }

    @Optional.Method(modid = Mods.Id.ET_FUTURUM)
    private static boolean brewing(TileEntityBrewingStand stand) {
        return EtFuturumMenus.brewing(stand);
    }

    private static boolean usable(Target target) {
        return target.tile() instanceof IInventory inventory
            && PortalContainerSession.activate(target, () -> inventory.isUseableByPlayer(target.player()));
    }

    private static class Ender {

        @Optional.Method(modid = Mods.Id.ENDER_IO)
        private static Status read(Target target) {
            if (!(target.tile() instanceof AbstractPoweredTaskEntity machine) || !usable(target)) return null;
            return Status.of(Energy.RF, machine.getEnergyStored(), machine.getMaxEnergyStored(), machine.getProgress());
        }
    }

    private static class Me {

        @Optional.Method(modid = Mods.Id.AE2)
        private static Status read(Target target) {
            if (!(target.tile() instanceof IAEPowerStorage storage) || !storage.isAEPublicPowerStorage()
                || storage.isInfinite()
                || !(target.tile() instanceof IGridHost host)) return null;
            var node = host.getGridNode(ForgeDirection.getOrientation(target.hit().sideHit));
            if (node == null || node.getGrid() == null
                || node.getWorld() != target.world()
                || node.getMachine() != host
                || !MeNetworkLinks.owned(
                    target.player()
                        .getUniqueID(),
                    node.getPlayerID())) {
                return null;
            }
            ISecurityGrid security = node.getGrid()
                .getCache(ISecurityGrid.class);
            if (security == null || !security.hasPermission(target.player(), SecurityPermissions.BUILD)) return null;
            double stored = storage.getAECurrentPower() * 1000;
            double capacity = storage.getAEMaxPower() * 1000;
            if (!(stored >= 0 && stored < Long.MAX_VALUE && capacity > 0 && capacity < Long.MAX_VALUE)) return null;
            return Status.of(Energy.AE, Math.round(stored), Math.round(capacity), -1);
        }
    }

    private static boolean accessible(Target target) {
        return !(target.tile() instanceof IInventory) || usable(target);
    }

    private static class Ic2 {

        @Optional.Method(modid = Mods.Id.INDUSTRIAL_CRAFT)
        private static Status read(Target target) {
            if (!(target.tile() instanceof IEnergyStorage storage) || !accessible(target)) return null;
            int capacity = storage.getCapacity();
            int stored = storage.getStored();
            if (capacity <= 0 || stored < 0) return null;
            return Status.of(Energy.EU, stored, capacity, -1);
        }
    }

    private static class Cofh {

        @Optional.Method(modid = Mods.Id.COFH_CORE)
        private static Status read(Target target) {
            var tile = target.tile();
            if (!(tile instanceof IEnergyReceiver) && !(tile instanceof IEnergyProvider) || !accessible(target))
                return null;
            var side = ForgeDirection.getOrientation(target.hit().sideHit);
            int capacity = tile instanceof IEnergyReceiver receiver ? receiver.getMaxEnergyStored(side)
                : ((IEnergyProvider) tile).getMaxEnergyStored(side);
            int stored = tile instanceof IEnergyReceiver receiver ? receiver.getEnergyStored(side)
                : ((IEnergyProvider) tile).getEnergyStored(side);
            if (capacity <= 0) {
                capacity = tile instanceof IEnergyReceiver receiver
                    ? receiver.getMaxEnergyStored(ForgeDirection.UNKNOWN)
                    : ((IEnergyProvider) tile).getMaxEnergyStored(ForgeDirection.UNKNOWN);
                stored = tile instanceof IEnergyReceiver receiver ? receiver.getEnergyStored(ForgeDirection.UNKNOWN)
                    : ((IEnergyProvider) tile).getEnergyStored(ForgeDirection.UNKNOWN);
            }
            if (capacity <= 0 || stored < 0) return null;
            return Status.of(Energy.RF, stored, capacity, -1);
        }
    }
}
