package dev.immersiveportals.classic.compat;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import buildcraft.api.core.EnumColor;
import buildcraft.api.gates.IGate;
import buildcraft.api.transport.IPipe;
import buildcraft.api.transport.IPipeTile;
import buildcraft.core.GuiIds;
import buildcraft.core.lib.network.IGuiReturnHandler;
import buildcraft.transport.gui.ContainerGateInterface;
import buildcraft.transport.pipes.PipeItemsEmerald;
import buildcraft.transport.pipes.PipeItemsEmzuli;
import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.net.TileDescriptions;
import io.netty.buffer.Unpooled;

public class BuildCraftPipeMenu extends FmlMenu {

    private static final ThreadLocal<IGate> OPENING = new ThreadLocal<>();

    private final ForgeDirection side;
    private final byte[] state;
    private IPipe pipe;
    private IGate gate;

    private BuildCraftPipeMenu(ModContainer mod, int gui, TileEntity tile, IPipe pipe, ForgeDirection side) {
        super(mod, gui, tile);
        this.pipe = pipe;
        this.side = side;
        state = side == null ? TileDescriptions.EMPTY : new byte[] { (byte) side.ordinal() };
    }

    public static void open(IGate gate, Runnable action) {
        var previous = OPENING.get();
        OPENING.set(gate);
        try {
            action.run();
        } finally {
            if (previous == null) OPENING.remove();
            else OPENING.set(previous);
        }
    }

    protected static FmlMenu createMenu(ModContainer mod, int gui, TileEntity tile, byte[] state) {
        if (!(tile instanceof IPipeTile host)) return new FmlMenu(mod, gui, tile);
        var pipe = host.getPipe();
        ForgeDirection side = null;
        if (gui == GuiIds.GATES) {
            if (state == null) {
                var gate = OPENING.get();
                if (gate == null || gate.getPipe() != pipe || pipe.getGate(gate.getSide()) != gate) return null;
                side = gate.getSide();
            } else {
                if (state.length != 1) return null;
                side = ForgeDirection.getOrientation(Byte.toUnsignedInt(state[0]));
                if (side == ForgeDirection.UNKNOWN) return null;
            }
        }
        return new BuildCraftPipeMenu(mod, gui, tile, pipe, side);
    }

    @Override
    public byte[] describe(TileEntity tile) {
        return state;
    }

    @Override
    public boolean accepts(Block block, TileEntity tile) {
        if (!super.accepts(block, tile)) return false;
        var current = ((IPipeTile) tile).getPipe();
        if (pipe == null) pipe = current;
        return pipe != null && pipe == current && (gate == null || gate == pipe.getGate(side));
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        /*
         * Gate.openGui normally selects the side after FML returns. Bind it before the native access check.
         */
        if (side != null && gate == null) {
            if (!(menu instanceof ContainerGateInterface container) || pipe.getGate(side) == null) return null;
            gate = pipe.getGate(side);
            if (player instanceof EntityPlayerMP) container.setGate(side.ordinal());
        }
        return super.owner(menu, player);
    }

    @SideOnly(Side.CLIENT)
    public void filter(IGuiReturnHandler source, byte[] extra) {
        if (pipe instanceof PipeItemsEmzuli && extra != null && extra.length == 2) {
            PortalTileView.configure(1 + Byte.toUnsignedInt(extra[0]), Byte.toUnsignedInt(extra[1]));
        } else if (pipe instanceof PipeItemsEmerald && extra == null) {
            var data = Unpooled.buffer(1);
            try {
                source.writeGuiData(data);
                if (data.readableBytes() == 1) PortalTileView.configure(0, data.readUnsignedByte());
            } finally {
                data.release();
            }
        }
    }

    @Override
    public boolean configure(EntityPlayerMP player, TileEntity tile, int key, int value, String text) {
        if (tile != target || !(tile instanceof IGuiReturnHandler receiver) || !text.isEmpty()) return false;
        int gui = guiId(tile.getBlockType());
        var data = Unpooled.buffer(2);
        try {
            if (gui == GuiIds.PIPE_LOGEMERALD_ITEM && pipe instanceof PipeItemsEmzuli colored
                && key > 0
                && key <= colored.slotColors.length
                && value <= EnumColor.VALUES.length) {
                data.writeByte(key - 1)
                    .writeByte(value);
            } else if (gui == GuiIds.PIPE_EMERALD_ITEM && pipe instanceof PipeItemsEmerald
                && key == 0
                && value < PipeItemsEmerald.FilterMode.values().length) {
                    data.writeByte(value);
                } else return false;
            receiver.readGuiData(data, player);
            return true;
        } finally {
            data.release();
        }
    }
}
