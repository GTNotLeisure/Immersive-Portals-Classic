package dev.immersiveportals.classic.compat;

import java.util.function.BooleanSupplier;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityDispenser;
import net.minecraft.tileentity.TileEntityHopper;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTankInfo;
import net.minecraftforge.fluids.IFluidHandler;

import com.gtnewhorizon.gtnhlib.capability.item.ItemSink;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.server.PortalTileTransfer;
import gregtech.api.interfaces.metatileentity.IMetaTileEntityItemPipe;
import gregtech.api.interfaces.tileentity.IColoredTileEntity;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.MetaPipeEntity;
import gregtech.api.metatileentity.implementations.MTEFluidPipe;
import gregtech.api.metatileentity.implementations.MTEItemPipe;

public class GtPipeOutputs {

    private GtPipeOutputs() {}

    @Optional.Method(modid = Mods.Id.GREG_TECH)
    private static PortalTileTransfer outlet(MetaPipeEntity pipe, ForgeDirection side) {
        if (!pipe.isConnectedAtSide(side) || !(pipe.getBaseMetaTileEntity() instanceof TileEntity host)) return null;
        var transfer = PortalTileTransfer.find(host, side);
        return transfer != null && transfer.emitter() == pipe ? transfer : null;
    }

    @Optional.Method(modid = Mods.Id.GREG_TECH)
    private static boolean connected(PortalTileTransfer transfer) {
        var pipe = (MetaPipeEntity) transfer.emitter();
        if (!transfer.sameDevices() || !pipe.isConnectedAtSide(transfer.side())
            || transfer.receiver() instanceof MetaPipeEntity other && !other.isConnectedAtSide(transfer.incoming()))
            return false;
        if (!(transfer.target() instanceof IColoredTileEntity target)) return true;
        int color = pipe.getBaseMetaTileEntity()
            .getColorization();
        if (color < 0) return true;
        int remote = target.getColorization();
        return remote < 0 || color == remote;
    }

    /*
     * The sorted GT network can choose a distant outlet. The inventory debit still belongs to the original pipe.
     */
    @Optional.Method(modid = Mods.Id.GREG_TECH)
    public static ItemSink items(Object emitter, Object sender, ForgeDirection side) {
        if (!(emitter instanceof MTEItemPipe pipe) || !(sender instanceof TileEntity tile)
            || !(sender instanceof IGregTechTileEntity host)) return null;
        var transfer = outlet(pipe, side);
        if (transfer == null || transfer.target() == tile
            || !(host.getMetaTileEntity() instanceof IMetaTileEntityItemPipe input)
            || transfer.receiver() == input) return null;
        var source = new Cell(
            transfer.origin()
                .world(),
            tile.xCoord,
            tile.yCoord,
            tile.zCoord);
        var path = new Items(transfer, source, tile, input);
        return path.getAsBoolean() ? GtItemSink.open(transfer, path) : null;
    }

    private record Items(PortalTileTransfer transfer, Cell source, TileEntity sender, Object input)
        implements BooleanSupplier {

        @Override
        @Optional.Method(modid = Mods.Id.GREG_TECH)
        public boolean getAsBoolean() {
            var origin = (IMetaTileEntityItemPipe) input;
            if (source.tile() != sender || ((IGregTechTileEntity) sender).getMetaTileEntity() != input
                || origin.getBaseMetaTileEntity() != sender
                || !origin.pipeCapacityCheck()
                || !connected(transfer)) return false;
            var pipe = (MTEItemPipe) transfer.emitter();
            if (!pipe.pipeCapacityCheck() || !pipe.getBaseMetaTileEntity()
                .getCoverAtSide(transfer.side())
                .letsItemsOut(-1)) return false;
            var target = transfer.target();
            if (target instanceof TileEntityHopper || target instanceof TileEntityDispenser)
                return (target.getBlockMetadata() & 7) != transfer.incoming()
                    .ordinal();
            if (transfer.receiver() instanceof MetaPipeEntity) {
                return transfer.receiver() instanceof IMetaTileEntityItemPipe receiving && receiving.pipeCapacityCheck()
                    && pipe.getBaseMetaTileEntity()
                        .getCoverAtSide(transfer.side())
                        .letsItemsOut(-2)
                    && receiving.getBaseMetaTileEntity()
                        .getCoverAtSide(transfer.incoming())
                        .letsItemsIn(-2);
            }
            return true;
        }
    }

    @Optional.Method(modid = Mods.Id.GREG_TECH)
    public static IFluidHandler tank(Object emitter, ForgeDirection side, int index) {
        if (!(emitter instanceof MTEFluidPipe pipe) || (pipe.mLastReceivedFrom & side.flag) != 0) return null;
        var fluid = pipe.mFluids[index];
        if (fluid == null) return null;
        var transfer = outlet(pipe, side);
        if (transfer == null || !(transfer.target() instanceof IFluidHandler handler)) return null;
        return new Tank(transfer, handler, index, fluid);
    }

    private record Tank(PortalTileTransfer transfer, IFluidHandler handler, int index, FluidStack fluid)
        implements IFluidHandler {

        @Optional.Method(modid = Mods.Id.GREG_TECH)
        private boolean current() {
            var pipe = (MTEFluidPipe) transfer.emitter();
            var side = transfer.side();
            return PortalConfig.fluidOutputsThroughPortals && pipe.mFluids[index] == fluid
                && fluid.amount > 0
                && (pipe.mLastReceivedFrom & side.flag) == 0
                && connected(transfer)
                && pipe.getBaseMetaTileEntity()
                    .getCoverAtSide(side)
                    .letsFluidOut(fluid.getFluid())
                && (!(handler instanceof IGregTechTileEntity host) || host.getCoverAtSide(transfer.incoming())
                    .letsFluidIn(fluid.getFluid()))
                && transfer.valid();
        }

        /*
         * GT drains this lane immediately after the final simulation. A committed call already owns that debit.
         */
        @Override
        public int fill(ForgeDirection from, FluidStack resource, boolean commit) {
            if (commit) return handler.fill(transfer.incoming(), resource, true);
            if (!current() || !fluid.isFluidEqual(resource)) return 0;
            int amount = handler.fill(transfer.incoming(), resource.copy(), false);
            return amount > 0 && current() ? Math.min(amount, resource.amount) : 0;
        }

        @Override
        public boolean canFill(ForgeDirection from, Fluid type) {
            return type == fluid.getFluid() && current() && handler.canFill(transfer.incoming(), type);
        }

        @Override
        public FluidTankInfo[] getTankInfo(ForgeDirection from) {
            return current() ? handler.getTankInfo(transfer.incoming()) : new FluidTankInfo[0];
        }

        @Override
        public FluidStack drain(ForgeDirection from, FluidStack resource, boolean commit) {
            return null;
        }

        @Override
        public FluidStack drain(ForgeDirection from, int amount, boolean commit) {
            return null;
        }

        @Override
        public boolean canDrain(ForgeDirection from, Fluid type) {
            return false;
        }
    }
}
