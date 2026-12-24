package dev.immersiveportals.classic.compat;

import java.util.function.Predicate;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.IFluidHandler;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.server.PortalTileTransfer;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEHatchCokeOven;
import gregtech.api.metatileentity.implementations.MTEHatchOutput;
import gregtech.api.util.GTUtility;
import gregtech.common.tileentities.boilers.MTEBoiler;
import gregtech.common.tileentities.machines.multi.MTECokeOven;

public class GtFluidTransfers {

    public interface Controller {

        boolean ipclassic$hasOutlet(Object outlet);
    }

    private static boolean moving;

    private GtFluidTransfers() {}

    /*
     * GT tests the predicate after simulating both handlers, immediately before draining the accepted candidate.
     */
    @Optional.Method(modid = Mods.Id.GREG_TECH)
    public static void move(PortalTileTransfer transfer, Object machine, IFluidHandler source, IFluidHandler target,
        ForgeDirection drainSide, int limit, Predicate<FluidStack> filter) {
        if (moving || machine != transfer.emitter()
            || target != transfer.target()
            || source == target
            || !PortalConfig.fluidOutputsThroughPortals) return;
        moving = true;
        try {
            GTUtility.moveFluid(
                source,
                target,
                drainSide,
                transfer.incoming(),
                limit,
                fluid -> (filter == null || filter.test(fluid)) && permits(transfer, machine, source, drainSide, fluid)
                    && PortalConfig.fluidOutputsThroughPortals
                    && transfer.valid());
        } finally {
            moving = false;
        }
    }

    @Optional.Method(modid = Mods.Id.GREG_TECH)
    private static boolean permits(PortalTileTransfer transfer, Object machine, IFluidHandler source,
        ForgeDirection drainSide, FluidStack fluid) {
        if (!(transfer.source() instanceof IGregTechTileEntity host) || host.getMetaTileEntity() != machine)
            return false;
        var side = transfer.side();
        /*
         * Boiler subclasses choose their own output faces, including the front of solar boilers.
         */
        if (machine instanceof MTEBoiler) return host == source && drainSide == side;
        if (side != host.getFrontFacing() || machine instanceof MTEHatchOutput && !host.isAllowedToWork()) return false;
        if (host == source) return drainSide == side;
        /*
         * Older coke ovens drain their internal controller with UNKNOWN. The hatch and its cover still own the outlet.
         */
        if (drainSide != ForgeDirection.UNKNOWN || !(machine instanceof MTEHatchCokeOven hatch)
            || hatch.getCapacity() <= 0
            || !(source instanceof MTECokeOven oven)
            || !oven.isValid()
            || !oven.mMachine
            || oven.mStructureChanged
            || !(oven instanceof Controller controller)
            || !controller.ipclassic$hasOutlet(hatch)
            || !(oven.getBaseMetaTileEntity() instanceof TileEntity base)
            || base == transfer.target()
            || !(base.getWorldObj() instanceof WorldServer world)) return false;
        var cell = new Cell(world, base.xCoord, base.yCoord, base.zCoord);
        return cell.tile() == base && transfer.origin()
            .permits(cell)
            && host.getCoverAtSide(side)
                .letsFluidOut(fluid.getFluid());
    }
}
