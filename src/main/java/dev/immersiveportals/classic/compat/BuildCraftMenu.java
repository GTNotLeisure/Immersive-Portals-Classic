package dev.immersiveportals.classic.compat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTSizeTracker;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.fluids.FluidRegistry;

import buildcraft.api.filler.FillerManager;
import buildcraft.builders.TileBuilder;
import buildcraft.builders.TileFiller;
import buildcraft.core.DefaultProps;
import buildcraft.core.GuiIds;
import buildcraft.core.builders.patterns.FillerPattern;
import buildcraft.core.lib.network.command.CommandWriter;
import buildcraft.core.lib.network.command.ICommandReceiver;
import buildcraft.factory.TileRefinery;
import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.Optional;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.net.TileDescriptions;
import dev.immersiveportals.classic.portal.TileMenuAdapter;
import dev.immersiveportals.classic.server.PortalTileMenus;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

public class BuildCraftMenu extends FmlMenu implements TileMenuAdapter.Widgets {

    private static final int COMMAND = 0;
    private static final int UPDATE = 1;
    private static final Command[] ACTIONS = Command.values();
    private static final byte[][] EMPTY_FILTERS = { { 0 }, { 1 }, { 2 }, { 3 } };
    private final int screen;

    private enum Command {

        FILTER(GuiIds.REFINERY, "setFilter"),
        ERASE(GuiIds.BUILDER, "eraseFluidTank"),
        NAME(GuiIds.ARCHITECT_TABLE, "setName"),
        READ(GuiIds.ARCHITECT_TABLE, "setReadConfiguration"),
        FLAGS(GuiIds.FILLER, "setFlags"),
        PATTERN(GuiIds.FILLER, "setPattern"),
        PARAMETERS(GuiIds.FILLER, "setParameters");

        private final int gui;
        private final String name;

        Command(int gui, String name) {
            this.gui = gui;
            this.name = name;
        }

        private boolean valid(TileEntity tile, ByteBuf data) {
            int i = data.readerIndex();
            int length = data.readableBytes();
            return switch (this) {
                case FILTER -> length == 3 && data.getUnsignedByte(i) < 2
                    && (data.getShort(i + 1) == -1 || FluidRegistry.getFluid(data.getShort(i + 1)) != null);
                case ERASE -> length == Integer.BYTES && Mods.BuildCraftBuilders.isModLoaded()
                    && validTank(tile, data.getInt(i));
                case FLAGS -> length == 1 && data.getUnsignedByte(i) <= 1;
                case READ -> length == 1 && data.getUnsignedByte(i) <= 7;
                case NAME, PATTERN -> {
                    if (length < 4 || length > 132 || data.getInt(i) != length - 4) yield false;
                    var value = data.toString(i + 4, length - 4, StandardCharsets.UTF_8);
                    yield this == NAME ? value.length() <= DefaultProps.MAX_NAME_SIZE
                        : FillerManager.registry.getPattern(value) instanceof FillerPattern;
                }
                case PARAMETERS -> Mods.BuildCraftBuilders.isModLoaded() && validParameters(tile, data);
            };
        }
    }

    private BuildCraftMenu(ModContainer mod, int gui, TileEntity tile) {
        super(mod, gui, tile);
        screen = gui;
    }

    protected static FmlMenu createMenu(ModContainer mod, int gui, TileEntity tile) {
        if (tile instanceof ICommandReceiver) {
            for (var action : ACTIONS) if (action.gui == gui) return new BuildCraftMenu(mod, gui, tile);
        }
        return new FmlMenu(mod, gui, tile);
    }

    /*
     * Native progress packets skip empty filters and tank snapshots omit filter settings.
     */
    @Override
    @Optional.Method(modid = Mods.Id.BUILD_CRAFT_FACTORY)
    public byte[] describe(TileEntity tile) {
        if (!(tile instanceof TileRefinery refinery)) return TileDescriptions.EMPTY;
        int empty = (refinery.getFilter(0) == null ? 1 : 0) | (refinery.getFilter(1) == null ? 2 : 0);
        return EMPTY_FILTERS[empty];
    }

    @Override
    @SideOnly(Side.CLIENT)
    @Optional.Method(modid = Mods.Id.BUILD_CRAFT_FACTORY)
    public void update(TileEntity tile, byte[] state) {
        if (state.length != 1 || !(tile instanceof TileRefinery refinery)) return;
        if ((state[0] & 1) != 0) refinery.setFilter(0, null);
        if ((state[0] & 2) != 0) refinery.setFilter(1, null);
    }

    @Optional.Method(modid = Mods.Id.BUILD_CRAFT_BUILDERS)
    private static boolean validTank(TileEntity tile, int tank) {
        return tile instanceof TileBuilder builder && tank >= 0 && tank < builder.fluidTanks.length;
    }

    @Optional.Method(modid = Mods.Id.BUILD_CRAFT_BUILDERS)
    private static boolean validParameters(TileEntity tile, ByteBuf data) {
        if (!(tile instanceof TileFiller filler) || data.readableBytes() <= 4) return false;
        int length = data.readableBytes() - 4;
        if (data.getInt(data.readerIndex()) != length) return false;
        var bytes = new byte[length];
        data.getBytes(data.readerIndex() + 4, bytes);
        try {
            var tag = CompressedStreamTools.func_152457_a(bytes, new NBTSizeTracker(64 * 1024));
            int size = tag.getByte("length");
            var pattern = filler.currentPattern;
            if (size != pattern.maxParameters()) return false;
            for (int i = 0; i < size; i++) {
                String key = "p" + i;
                if (!tag.hasKey(key)) {
                    if (i < pattern.minParameters()) return false;
                    continue;
                }
                var parameter = pattern.createParameter(i);
                if (parameter == null || !parameter.getUniqueTag()
                    .equals(
                        tag.getCompoundTag(key)
                            .getString("kind")))
                    return false;
            }
            return true;
        } catch (IOException invalid) {
            return false;
        }
    }

    /*
     * The native command contains coordinates but no world. Only transmit the action within the active session.
     */
    @SideOnly(Side.CLIENT)
    public void send(String name, CommandWriter writer) {
        if (writer == null) return;
        for (var action : ACTIONS) {
            if (action.gui != screen || !action.name.equals(name)) continue;
            var data = Unpooled.buffer(64);
            try {
                data.writeByte(action.ordinal());
                writer.write(data);
                PortalTileView.sendWidget(Minecraft.getMinecraft().thePlayer.openContainer, COMMAND, data);
            } finally {
                data.release();
            }
            return;
        }
    }

    @Override
    public boolean handleWidget(EntityPlayer player, Container menu, int widget, byte[] payload) {
        if (player.openContainer != menu || target.isInvalid()) return false;
        if (player.worldObj.isRemote) return widget == UPDATE && BuildCraftState.restore(target, payload);
        if (widget != COMMAND || !(player instanceof EntityPlayerMP server)
            || payload.length < 2
            || !(target instanceof ICommandReceiver receiver)) return false;
        var data = Unpooled.wrappedBuffer(payload);
        try {
            int id = data.readUnsignedByte();
            if (id >= ACTIONS.length) return false;
            var action = ACTIONS[id];
            if (action.gui != screen || !action.valid(target, data)) return false;
            receiver.receiveCommand(action.name, Side.SERVER, server, data);
        } finally {
            data.release();
        }
        if (target.isInvalid() || player.openContainer != menu) return false;
        target.markDirty();
        if (screen == GuiIds.REFINERY) return true;
        var state = BuildCraftState.snapshot(target);
        if (state != null && state.length > 1) {
            var update = Unpooled.wrappedBuffer(state);
            try {
                PortalTileMenus.sendWidget(server, menu, UPDATE, update);
            } finally {
                update.release();
            }
        }
        return true;
    }
}
