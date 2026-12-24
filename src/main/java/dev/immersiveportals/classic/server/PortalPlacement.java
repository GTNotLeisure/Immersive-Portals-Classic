package dev.immersiveportals.classic.server;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.ForgeEventFactory;

import dev.immersiveportals.classic.api.PortalStructure.Cell;

public class PortalPlacement extends BlockSnapshot {

    private final Block proposed;
    private final ForgeDirection side;

    private PortalPlacement(Cell cell, Block previous, int metadata, Block proposed, ForgeDirection side) {
        super(cell.world(), cell.x(), cell.y(), cell.z(), previous, metadata, null);
        this.proposed = proposed;
        this.side = side;
    }

    public ForgeDirection side() {
        return side;
    }

    @Override
    public Block getCurrentBlock() {
        return proposed;
    }

    public static boolean allowed(EntityPlayerMP actor, Cell cell, Block previous, int metadata, Block proposed,
        ForgeDirection side) {
        if (side == null || side == ForgeDirection.UNKNOWN || !current(actor, cell, previous, metadata, side))
            return false;
        var snapshot = new PortalPlacement(cell, previous, metadata, proposed, side);
        var event = ForgeEventFactory.onPlayerBlockPlace(actor, snapshot, side);
        return !event.isCanceled() && snapshot.world == cell.world()
            && snapshot.replacedBlock == previous
            && current(actor, cell, previous, metadata, side);
    }

    private static boolean current(EntityPlayerMP actor, Cell cell, Block previous, int metadata, ForgeDirection side) {
        var world = cell.world();
        int x = cell.x(), y = cell.y(), z = cell.z();
        return actor.worldObj == world && actor.dimension == world.provider.dimensionId
            && PortalSignals.ready(world, x, y, z)
            && !world.func_73046_m()
                .isBlockProtected(world, x, y, z, actor)
            && world.canMineBlock(actor, x, y, z)
            && PortalSignals.ready(world, x, y, z)
            && new Cell(world, x - side.offsetX, y - side.offsetY, z - side.offsetZ).loaded()
            && world.getBlock(x, y, z) == previous
            && world.getBlockMetadata(x, y, z) == metadata
            && cell.tile() == null;
    }
}
