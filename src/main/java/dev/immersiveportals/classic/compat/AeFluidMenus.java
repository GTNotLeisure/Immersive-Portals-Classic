package dev.immersiveportals.classic.compat;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import com.glodblock.github.client.gui.container.ContainerIngredientBuffer;
import com.glodblock.github.client.gui.container.ContainerLevelMaintainer;
import com.glodblock.github.common.tile.TileFluidAutoFiller;
import com.glodblock.github.common.tile.TileLevelMaintainer;
import com.glodblock.github.inventory.gui.GuiType;
import com.glodblock.github.network.CPacketDumpTank;
import com.glodblock.github.network.CPacketLevelMaintainer;
import com.glodblock.github.network.CPacketLevelMaintainer.Action;
import com.glodblock.github.network.wrapper.FCNetworkWrapper;

import appeng.api.config.SecurityPermissions;
import appeng.api.networking.IGridHost;
import appeng.api.networking.security.ISecurityGrid;
import appeng.api.storage.StorageName;
import appeng.api.storage.data.IAEStack;
import appeng.container.AEBaseContainer;
import appeng.core.sync.AppEngPacketHandlerBase.PacketTypes;
import appeng.tile.AEBaseTile;
import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.PortalTileView;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;

public class AeFluidMenus extends FmlMenu {

    public interface Guarded {
    }

    private final int side;

    private AeFluidMenus(ModContainer mod, int gui, TileEntity target) {
        super(mod, gui, target);
        side = gui & 7;
    }

    public static FmlMenu createMenu(ModContainer mod, int gui, TileEntity tile) {
        if (!AeMenus.guarded() || !Guarded.class.isAssignableFrom(FCNetworkWrapper.class)
            || !(tile instanceof AEBaseTile)
            || (gui & 7) >= ForgeDirection.UNKNOWN.ordinal()) return null;
        var type = GuiType.getByOrdinal(gui >>> 3);
        if (type == null) return null;
        return switch (type) {
            case FLUID_AUTO_FILLER, LEVEL_MAINTAINER, OC_PATTERN_EDITOR, INGREDIENT_BUFFER, LARGE_INGREDIENT_BUFFER, FLUID_PACKET_DECODER, FLUID_PATTERN_ENCODER, GUI_SUPER_STOCK_REPLENISHER -> new AeFluidMenus(
                mod,
                gui,
                tile);
            default -> null;
        };
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        return menu instanceof AEBaseContainer ? super.owner(menu, player) : null;
    }

    @Override
    public boolean allowed(EntityPlayerMP player, TileEntity tile, int side) {
        if (this.side != side) return false;
        if (!(tile instanceof IGridHost host)) return true;
        var node = host.getGridNode(ForgeDirection.UNKNOWN);
        var grid = node == null ? null : node.getGrid();
        if (grid == null) return false;
        ISecurityGrid security = grid.getCache(ISecurityGrid.class);
        if (security == null || !security.hasPermission(player, SecurityPermissions.BUILD)) return false;
        if (tile instanceof TileLevelMaintainer) return security.hasPermission(player, SecurityPermissions.CRAFT);
        return !(tile instanceof TileFluidAutoFiller) || security.hasPermission(player, SecurityPermissions.INJECT);
    }

    @SideOnly(Side.CLIENT)
    public static boolean forward(IMessage message) {
        if (!PortalTileView.active(AeFluidMenus.class)) return false;
        if (message instanceof CPacketDumpTank || message instanceof CPacketLevelMaintainer) {
            var data = Unpooled.buffer(16, 16);
            try {
                message.toBytes(data);
                PortalTileView.sendPacket(data);
            } finally {
                data.release();
            }
        }
        return true;
    }

    @Override
    public boolean handlePacket(EntityPlayerMP player, TileEntity tile, byte[] payload) {
        var menu = player.openContainer;
        if (owner(menu, player) != tile) return false;
        // The addon uses a short tank index or an action, index and long amount. AE slot messages use 12 or 21 bytes.
        if (payload.length != 2 && payload.length != 16 && payload.length != 9 && payload.length != 25)
            return super.handlePacket(player, tile, payload);
        var data = Unpooled.wrappedBuffer(payload);
        try {
            if (payload.length == 2 && menu instanceof ContainerIngredientBuffer buffer && buffer.getTile() == tile) {
                int index = data.readShort();
                if (index < 0 || index >= buffer.getTile()
                    .getInternalFluid()
                    .getSlots() || !buffer.canDumpTank(index)) return false;
                buffer.dumpTank(index);
                return true;
            }
            if (!(menu instanceof ContainerLevelMaintainer level) || level.getTile() != tile) return false;
            if (payload.length == 16) return maintain(level, data);
            if (payload.length < 9 || data.readInt() != PacketTypes.PACKET_VIRTUAL_SLOT.ordinal()) return false;
            int slot = data.readInt(), kind = data.readUnsignedByte();
            if (slot < 0 || slot >= level.getTile().requests.length) return false;
            var stack = AePhantomSlots.choice(kind, data);
            if (stack == null && (kind != 0 || payload.length != 9)) return false;
            var slots = new Int2ObjectOpenHashMap<IAEStack<?>>(1);
            slots.put(slot, stack);
            level.receiveSlotStacks(StorageName.NONE, slots);
            return true;
        } finally {
            data.release();
        }
    }

    private static boolean maintain(ContainerLevelMaintainer menu, ByteBuf data) {
        int ordinal = data.readInt(), index = data.readInt();
        long amount = data.readLong();
        var actions = Action.values();
        if (ordinal < 0 || ordinal >= actions.length || amount < 0) return false;
        var action = actions[ordinal];
        var tile = menu.getTile();
        if (action == Action.ToggleLiteMode || action == Action.ClearLiteMode) {
            if (index != -1 || amount != 0) return false;
            if (action == Action.ToggleLiteMode) tile.toggleLiteMode();
            else tile.clearLiteMode();
        } else {
            if (index < 0 || index >= tile.requests.length || tile.requests[index] == null) return false;
            switch (action) {
                case Quantity -> tile.updateQuantity(index, amount);
                case Batch -> tile.updateBatchSize(index, amount);
                case Enable, Disable -> {
                    if (amount != 0) return false;
                    tile.updateStatus(index, action == Action.Disable);
                }
                default -> {
                    return false;
                }
            }
        }
        menu.updateGui();
        return true;
    }
}
