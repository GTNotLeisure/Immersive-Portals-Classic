package dev.immersiveportals.classic.compat;

import java.io.IOException;
import java.util.IdentityHashMap;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import appeng.api.config.Settings;
import appeng.api.config.Upgrades;
import appeng.api.util.IConfigurableObject;
import appeng.block.AEBaseTileBlock;
import appeng.container.AEBaseContainer;
import appeng.container.implementations.ContainerMEMonitorable;
import appeng.container.slot.SlotFake;
import appeng.core.sync.AppEngPacket;
import appeng.core.sync.AppEngPacketHandlerBase.PacketTypes;
import appeng.core.sync.GuiBridge;
import appeng.core.sync.GuiHostType;
import appeng.core.sync.network.AppEngServerPacketHandler;
import appeng.core.sync.packets.PacketClickOrDragFakeSlot;
import appeng.core.sync.packets.PacketConfigButton;
import appeng.core.sync.packets.PacketInventoryAction;
import appeng.core.sync.packets.PacketSwapSlots;
import appeng.core.sync.packets.PacketValueConfig;
import appeng.helpers.InventoryAction;
import appeng.tile.AEBaseTile;
import appeng.tile.storage.TileIOPort;
import cpw.mods.fml.common.ModContainer;
import dev.immersiveportals.classic.mixins.late.AccessorPortalAeHost;
import dev.immersiveportals.classic.portal.TileMenuAdapter;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.Unpooled;

public class AeMenus implements TileMenuAdapter {

    public interface Guarded {
    }

    private static class Screens {

        private static final Map<Block, GuiBridge> BLOCKS = new IdentityHashMap<>();
        private static final Map<Class<?>, GuiBridge> TYPES = new IdentityHashMap<>();

        static {
            // Derive candidates from the native registry. Item screens, multipart hosts, terminals and
            // secondary tabs have different permission and packet protocols.
            for (var bridge : GuiBridge.values()) {
                if (bridge.getType() != GuiHostType.WORLD || bridge.getContainerClass() == null
                    || !AEBaseContainer.class.isAssignableFrom(bridge.getContainerClass())
                    || ContainerMEMonitorable.class.isAssignableFrom(bridge.getContainerClass())) continue;
                var type = ((AccessorPortalAeHost) (Object) bridge).ipclassic$tileClass();
                if (type == null || !AEBaseTile.class.isAssignableFrom(type)
                    || !IInventory.class.isAssignableFrom(type)) continue;
                // Two screens for the same host need an explicit binding from the addon.
                if (TYPES.containsKey(type)) TYPES.put(type, null);
                else TYPES.put(type, bridge);
            }
        }

        private static GuiBridge find(Block block) {
            if (!(block instanceof AEBaseTileBlock host)) return null;
            var registered = BLOCKS.get(block);
            if (registered != null) return registered;
            var tile = host.getTileEntityClass();
            if (tile == null) return null;
            // An add-on may derive from a more specific AE2 machine, such as the advanced inscriber.
            if (TYPES.containsKey(tile)) return TYPES.get(tile);
            Class<?> closest = null;
            for (var candidate : TYPES.keySet()) {
                if (candidate.isAssignableFrom(tile) && (closest == null || closest.isAssignableFrom(candidate))) {
                    closest = candidate;
                }
            }
            return closest == null ? null : TYPES.get(closest);
        }
    }

    public static boolean guarded() {
        return Guarded.class.isAssignableFrom(AppEngServerPacketHandler.class)
            && AccessorPortalAeHost.class.isAssignableFrom(GuiBridge.class);
    }

    public static boolean match(Container menu, EntityPlayer player, TileEntity tile) {
        return !(menu instanceof AEBaseContainer ae) || guarded() && ae.getTileEntity() == tile
            && ae.getPlayerInv() == player.inventory
            && ae.isValidContainer();
    }

    /**
     * Add another AE2 block using a supported native screen. Its actual tile, container, permissions and
     * packet types still have to match that screen on every side of the connection.
     */
    public static boolean register(Block block, GuiBridge screen) {
        if (!(block instanceof AEBaseTileBlock host) || screen == null
            || !Mods.aeSupported()
            || !guarded()
            || host.getTileEntityClass() == null
            || screen.getType() != GuiHostType.WORLD
            || screen.getContainerClass() == null
            || !AEBaseContainer.class.isAssignableFrom(screen.getContainerClass())
            || ContainerMEMonitorable.class.isAssignableFrom(screen.getContainerClass())) return false;
        var type = ((AccessorPortalAeHost) (Object) screen).ipclassic$tileClass();
        if (type == null || !AEBaseTile.class.isAssignableFrom(type)
            || !IInventory.class.isAssignableFrom(type)
            || !type.isAssignableFrom(host.getTileEntityClass())) return false;
        return Screens.BLOCKS.putIfAbsent(block, screen) == null;
    }

    @Override
    public ModContainer mod() {
        return Mods.AppliedEnergistics.container();
    }

    @Override
    public int guiId(Block block) {
        var bridge = Screens.find(block);
        return bridge == null ? -1 : bridge.ordinal() << 5;
    }

    @Override
    public int guiId(Block block, int side) {
        return guiId(block) | side;
    }

    @Override
    public boolean accepts(Block block, TileEntity tile) {
        var bridge = Screens.find(block);
        return bridge != null && tile != null
            && block instanceof AEBaseTileBlock host
            && host.getTileEntityClass() == tile.getClass()
            && bridge.CorrectTileOrPart(tile);
    }

    @Override
    public boolean allowed(EntityPlayerMP player, TileEntity tile, int side) {
        var bridge = Screens.find(tile.getBlockType());
        if (side < 0 || side >= ForgeDirection.UNKNOWN.ordinal() || !(tile instanceof AEBaseTile host)) return false;
        // The upward face of an ME Chest opens the stored cell's terminal instead of the slot inventory.
        return bridge != null && (bridge != GuiBridge.GUI_CHEST || host.getUp()
            .ordinal() != side)
            && bridge.hasPermissions(
                tile,
                tile.xCoord,
                tile.yCoord,
                tile.zCoord,
                ForgeDirection.getOrientation(side),
                player);
    }

    @Override
    public int orientation(TileEntity tile) {
        var host = (AEBaseTile) tile;
        return host.getForward()
            .ordinal()
            | host.getUp()
                .ordinal() << 3;
    }

    @Override
    public byte[] describe(TileEntity tile) {
        return new byte[] { (byte) orientation(tile) };
    }

    @Override
    public void update(TileEntity tile, byte[] state) {
        if (!(tile instanceof AEBaseTile host) || !host.getWorldObj().isRemote
            || state.length != 1
            || (state[0] & 7) > 6
            || (state[0] & 0xFF) >> 3 > 6) throw new IllegalArgumentException("Invalid AE2 tile orientation");
        if (orientation(tile) != state[0]) {
            host.setOrientation(
                ForgeDirection.getOrientation(state[0] & 7),
                ForgeDirection.getOrientation(state[0] >> 3));
        }
    }

    @Override
    public TileEntity owner(Container menu) {
        if (!(menu instanceof AEBaseContainer container)) return null;
        var tile = container.getTileEntity();
        if (tile == null) return null;
        var bridge = Screens.find(tile.getBlockType());
        return bridge != null && bridge.getContainerClass() == menu.getClass() ? tile : null;
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        var tile = owner(menu);
        return tile != null && player != null && match(menu, player, tile) ? tile : null;
    }

    @Override
    public boolean handlePacket(EntityPlayerMP player, TileEntity tile, byte[] payload) {
        if (!(player.openContainer instanceof AEBaseContainer menu) || owner(menu) != tile) return false;
        return dispatch(player, tile, menu, payload, true);
    }

    public static boolean handleSlots(EntityPlayerMP player, TileEntity tile, byte[] payload) {
        return player.openContainer instanceof AEBaseContainer menu && dispatch(player, tile, menu, payload, false);
    }

    private static boolean dispatch(EntityPlayerMP player, TileEntity tile, AEBaseContainer menu, byte[] payload,
        boolean settings) {
        if (menu.getTileEntity() != tile || menu.getPlayerInv() != player.inventory || !menu.isValidContainer())
            return false;
        var data = Unpooled.wrappedBuffer(payload);
        try {
            if (!permits(menu, data.duplicate(), settings)) return false;
            // These native decoders accept only their own payload, with the type word already consumed.
            AppEngPacket action = switch (PacketTypes.getPacket(data.readInt())) {
                case PACKET_SWAP_SLOTS -> new PacketSwapSlots(data);
                case PACKET_INVENTORY_ACTION -> new PacketInventoryAction(data);
                case PACKET_CLICK_OR_DRAG_FAKE_SLOT -> new PacketClickOrDragFakeSlot(data);
                case PACKET_CONFIG_BUTTON -> new PacketConfigButton(data);
                case PACKET_VALUE_CONFIG -> new PacketValueConfig(data);
                default -> null;
            };
            if (action == null || player.openContainer != menu || menu.getTileEntity() != tile) return false;
            action.serverPacketData(null, action, player);
            return true;
        } catch (IOException | IndexOutOfBoundsException invalid) {
            return false;
        } finally {
            data.release();
        }
    }

    private static boolean permits(AEBaseContainer menu, ByteBuf data, boolean settings) {
        int length = data.readableBytes();
        if (length < 9 || length > 48) return false;
        int type = data.readInt();
        if (length == 12 && type == PacketTypes.PACKET_SWAP_SLOTS.ordinal()) {
            int a = data.readInt(), b = data.readInt();
            if (a == b || !validSlot(menu, a) || !validSlot(menu, b)) return false;
            var source = menu.getSlot(a);
            return source.inventory == menu.getPlayerInv() && source.getSlotIndex() >= 0
                && source.getSlotIndex() < 9
                && menu.getSlot(b)
                    .getSlotStackLimit() != 64;
        }
        if (length == 21 && type == PacketTypes.PACKET_INVENTORY_ACTION.ordinal()) {
            int action = data.readInt(), slot = data.readInt();
            if (!validSlot(menu, slot) || data.readLong() != 0 || data.readByte() != 0) return false;
            if (action == InventoryAction.MOVE_REGION.ordinal()) return true;
            return menu.getSlot(slot) instanceof SlotFake && (action == InventoryAction.PICKUP_OR_SET_DOWN.ordinal()
                || action == InventoryAction.PLACE_SINGLE.ordinal()
                || action == InventoryAction.SPLIT_OR_PLACE_SINGLE.ordinal());
        }
        if (type == PacketTypes.PACKET_CLICK_OR_DRAG_FAKE_SLOT.ordinal()) {
            if (length != 10 && length != 17 || data.readUnsignedByte() > 1) return false;
            int present = data.readUnsignedByte();
            if (present != (length == 10 ? 0 : 1)) return false;
            if (present != 0) {
                // Vanilla's untagged stack encoding. Never decode a client-supplied compressed tag here.
                int id = data.readShort(), count = data.readByte(), damage = data.readShort();
                if (id < 0 || count < 1 || damage < 0 || data.readShort() != -1) return false;
                var item = Item.getItemById(id);
                if (item == null || count > new ItemStack(item, 1, damage).getMaxStackSize()) return false;
            }
            int slot = data.readInt();
            return validSlot(menu, slot) && menu.getSlot(slot) instanceof SlotFake;
        }
        if (!settings) return false;
        var tile = menu.getTileEntity();
        var bridge = tile == null ? null : Screens.find(tile.getBlockType());
        if (bridge == null || bridge.getContainerClass() != menu.getClass() || !bridge.CorrectTileOrPart(tile))
            return false;
        if (length == 9 && type == PacketTypes.PACKET_CONFIG_BUTTON.ordinal()) {
            int setting = data.readInt();
            if (data.readUnsignedByte() > 1) return false;
            if (setting == Settings.RESHUFFLE_ACCESS.ordinal()) {
                return (bridge == GuiBridge.GUI_DRIVE || bridge == GuiBridge.GUI_CHEST)
                    && tile instanceof IConfigurableObject configurable
                    && configurable.getConfigManager()
                        .getSettings()
                        .contains(Settings.RESHUFFLE_ACCESS);
            }
            if (bridge == GuiBridge.GUI_CONDENSER) return setting == Settings.CONDENSER_OUTPUT.ordinal();
            if (bridge != GuiBridge.GUI_IOPORT || !(tile instanceof TileIOPort port)) return false;
            return setting == Settings.OPERATION_MODE.ordinal() || setting == Settings.FULLNESS_MODE.ordinal()
                || setting == Settings.REDSTONE_CONTROLLED.ordinal()
                    && port.getInstalledUpgrades(Upgrades.REDSTONE) > 0;
        }
        if (bridge != GuiBridge.GUI_ADVANCED_INSCRIBER || type != PacketTypes.PACKET_VALUE_CONFIG.ordinal())
            return false;
        try (var input = new ByteBufInputStream(data)) {
            return input.readUTF()
                .equals("AdvancedInscriber.Lock") && switch (input.readUTF()) {
                case "top:true", "top:false", "bottom:true", "bottom:false" -> input.available() == 0;
                default -> false;
            };
        } catch (IOException invalid) {
            return false;
        }
    }

    private static boolean validSlot(Container menu, int slot) {
        return slot >= 0 && slot < menu.inventorySlots.size();
    }
}
