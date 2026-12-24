package dev.immersiveportals.classic.server;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.api.PortalConnections.Link;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.Mods;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;

public record PortalTileTransfer(Cell origin, TileEntity source, ForgeDirection side, Link link, TileEntity target,
    Object emitter, Object receiver) {

    public PortalTileTransfer(Cell origin, TileEntity source, ForgeDirection side, Link link, TileEntity target) {
        this(origin, source, side, link, target, device(source), device(target));
    }

    private static Object device(TileEntity tile) {
        return Mods.GregTech.isModLoaded() ? machine(tile) : tile;
    }

    /*
     * A GT host can outlive its machine or pipe. The replacement did not participate in the simulation.
     */
    @Optional.Method(modid = Mods.Id.GREG_TECH)
    private static Object machine(TileEntity tile) {
        if (!(tile instanceof IGregTechTileEntity host)) return tile;
        var machine = host.getMetaTileEntity();
        return machine != null && machine.getBaseMetaTileEntity() == host ? machine : null;
    }

    /*
     * A single native transfer can cross one opening. Neither neighbor cache retains the other world's tile.
     */
    public static PortalTileTransfer find(TileEntity source, ForgeDirection side) {
        if (!(source.getWorldObj() instanceof WorldServer world)) return null;
        int x = source.xCoord, y = source.yCoord, z = source.zCoord;
        var link = PortalNeighbors.open(world, x, y, z, side);
        if (link == null) return null;
        var origin = new Cell(world, x, y, z);
        var target = new Cell(link.world(), link.x(), link.y(), link.z()).tile();
        if (target == null || target == source || origin.tile() != source) return null;
        var transfer = new PortalTileTransfer(origin, source, side, link, target);
        return transfer.emitter == null || transfer.receiver == null || transfer.emitter == transfer.receiver ? null
            : transfer;
    }

    public ForgeDirection incoming() {
        return link.direction()
            .getOpposite();
    }

    public boolean sameDevices() {
        return emitter != null && receiver != null
            && emitter != receiver
            && device(source) == emitter
            && device(target) == receiver;
    }

    /*
     * Recheck the face instance as well as coordinates after native callbacks that can replace the gate or machines.
     */
    public boolean valid() {
        var current = PortalNeighbors.open(origin.world(), origin.x(), origin.y(), origin.z(), side);
        return link.sameRoute(current) && origin.tile() == source
            && new Cell(link.world(), link.x(), link.y(), link.z()).tile() == target
            && sameDevices();
    }
}
