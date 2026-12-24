package dev.immersiveportals.classic.compat;

import java.nio.ByteBuffer;

import net.minecraft.block.Block;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.registry.GameRegistry;
import crazypants.enderio.GuiHandler;
import crazypants.enderio.machine.AbstractPoweredTaskEntity;
import crazypants.enderio.machine.IoMode;
import crazypants.enderio.machine.RedstoneControlMode;
import crazypants.enderio.machine.alloy.ContainerAlloySmelter;
import crazypants.enderio.machine.alloy.TileAlloySmelter;
import crazypants.enderio.machine.crusher.ContainerCrusher;
import crazypants.enderio.machine.crusher.TileCrusher;
import crazypants.enderio.machine.gui.IContainerWithTileEntity;
import crazypants.enderio.power.Capacitors;
import dev.immersiveportals.classic.mixins.late.AccessorPortalGrindingBall;
import dev.immersiveportals.classic.portal.TileMenuAdapter;

public class EnderMenus implements TileMenuAdapter {

    public static final int REDSTONE = 0;
    public static final int ALLOY_MODE = 1;
    public static final int RESET_SIDES = 2;
    public static final int SIDE = 3;
    private static final int SIZE = 26;

    private static class Choices {

        private static final IoMode[] MODES = IoMode.values();
        private static final Capacitors[] CAPACITORS = Capacitors.values();
        private static final TileAlloySmelter.Mode[] ALLOY = TileAlloySmelter.Mode.values();
    }

    @Override
    public ModContainer mod() {
        return Mods.EnderIO.container();
    }

    @Override
    public int guiId(Block block) {
        if (block == null) return -1;
        if (block == GameRegistry.findBlock(Mods.EnderIO.getID(), "blockSagMill")) return GuiHandler.GUI_ID_CRUSHER;
        if (block == GameRegistry.findBlock(Mods.EnderIO.getID(), "blockAlloySmelter"))
            return GuiHandler.GUI_ID_ALLOY_SMELTER;
        return -1;
    }

    @Override
    public boolean accepts(Block block, TileEntity tile) {
        if (tile == null) return false;
        return switch (guiId(block)) {
            case GuiHandler.GUI_ID_CRUSHER -> tile.getClass() == TileCrusher.class
                && tile instanceof AccessorPortalGrindingBall;
            case GuiHandler.GUI_ID_ALLOY_SMELTER -> tile.getClass() == TileAlloySmelter.class;
            default -> false;
        };
    }

    @Override
    public TileEntity owner(Container menu) {
        if (menu.getClass() != ContainerCrusher.class && menu.getClass() != ContainerAlloySmelter.class) return null;
        return ((IContainerWithTileEntity) menu).getTileEntity();
    }

    @Override
    public byte[] describe(TileEntity tile) {
        var machine = (AbstractPoweredTaskEntity) tile;
        var state = ByteBuffer.allocate(SIZE);
        state.put((byte) machine.getFacing())
            .put(
                (byte) machine.getRedstoneControlMode()
                    .ordinal());
        state.put(
            (byte) machine.getCapacitorType()
                .ordinal());
        state.put(
            (byte) (tile instanceof TileAlloySmelter smelter ? smelter.getMode()
                .ordinal() : 0));
        for (var side : ForgeDirection.VALID_DIRECTIONS) state.put(
            (byte) machine.getIoMode(side)
                .ordinal());
        state.putInt(machine.getEnergyStored())
            .putFloat(machine.getProgress());
        if (tile instanceof AccessorPortalGrindingBall mill) {
            var ball = mill.ipclassic$ball();
            state.putInt(mill.ipclassic$used())
                .putInt(ball == null ? 0 : ball.getDurationMJ());
        }
        return state.array();
    }

    @Override
    public void update(TileEntity tile, byte[] bytes) {
        if (bytes.length != SIZE || !tile.getWorldObj().isRemote) return;
        var state = ByteBuffer.wrap(bytes);
        var machine = (AbstractPoweredTaskEntity) tile;
        int facing = state.get(), redstone = state.get(), capacitor = state.get(), mode = state.get();
        if (facing < 0 || facing >= ForgeDirection.UNKNOWN.ordinal()
            || redstone < 0
            || redstone >= RedstoneControlMode.VALUES.length
            || capacitor < 0
            || capacitor >= Choices.CAPACITORS.length
            || mode < 0
            || mode >= Choices.ALLOY.length) return;
        for (int i = 4; i < 10; i++) {
            if (state.get(i) < 0 || state.get(i) >= Choices.MODES.length) return;
        }
        machine.setFacing((short) facing);
        machine.setRedstoneControlMode(RedstoneControlMode.VALUES[redstone]);
        if (machine.getCapacitorType() != Choices.CAPACITORS[capacitor])
            machine.setCapacitor(Choices.CAPACITORS[capacitor]);
        if (tile instanceof TileAlloySmelter smelter) smelter.setMode(Choices.ALLOY[mode]);
        for (var side : ForgeDirection.VALID_DIRECTIONS) machine.setIoMode(side, Choices.MODES[state.get()]);
        machine.setEnergyStored(state.getInt());
        machine.setProgress(state.getFloat());
        if (tile instanceof AccessorPortalGrindingBall mill) {
            mill.ipclassic$used(state.getInt());
            mill.ipclassic$duration(state.getInt());
        }
    }

    @Override
    public boolean configure(TileEntity tile, int key, int value) {
        if (value < 0 || tile.getWorldObj().isRemote) return false;
        var machine = (AbstractPoweredTaskEntity) tile;
        if (key == REDSTONE && value < RedstoneControlMode.VALUES.length) {
            machine.setRedstoneControlMode(RedstoneControlMode.VALUES[value]);
        } else if (key == ALLOY_MODE && tile instanceof TileAlloySmelter smelter && value < Choices.ALLOY.length) {
            smelter.setMode(Choices.ALLOY[value]);
            tile.getWorldObj()
                .markBlockForUpdate(tile.xCoord, tile.yCoord, tile.zCoord);
        } else if (key == RESET_SIDES && value == IoMode.NONE.ordinal()) {
            machine.clearAllIoModes();
        } else if (key >= SIDE && key < SIDE + ForgeDirection.VALID_DIRECTIONS.length && value < Choices.MODES.length) {
            var side = ForgeDirection.getOrientation(key - SIDE);
            if (!machine.supportsMode(side, Choices.MODES[value])) return false;
            machine.setIoMode(side, Choices.MODES[value]);
        } else return false;
        return true;
    }
}
