package dev.immersiveportals.classic.compat;

import java.util.List;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.common.util.ForgeDirection;

import com.enderio.core.common.util.DyeColor;

import cpw.mods.fml.common.Optional;
import cpw.mods.fml.common.network.ByteBufUtils;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import crazypants.enderio.conduit.ConnectionMode;
import crazypants.enderio.conduit.IConduit;
import crazypants.enderio.conduit.IConduitBundle;
import crazypants.enderio.conduit.IExtractor;
import crazypants.enderio.conduit.gui.ExternalConnectionContainer;
import crazypants.enderio.conduit.gui.PacketFluidChannel;
import crazypants.enderio.conduit.gui.PacketFluidFilter;
import crazypants.enderio.conduit.gui.PacketSlotVisibility;
import crazypants.enderio.conduit.gui.item.PacketExistingItemFilterSnapshot;
import crazypants.enderio.conduit.gui.item.PacketExistingItemFilterSnapshot.Opcode;
import crazypants.enderio.conduit.gui.item.PacketModItemFilter;
import crazypants.enderio.conduit.item.FilterRegister;
import crazypants.enderio.conduit.item.IItemConduit;
import crazypants.enderio.conduit.item.ItemConduitNetwork;
import crazypants.enderio.conduit.item.filter.ExistingItemFilter;
import crazypants.enderio.conduit.item.filter.FuzzyMode;
import crazypants.enderio.conduit.item.filter.IItemFilter;
import crazypants.enderio.conduit.item.filter.ItemFilter;
import crazypants.enderio.conduit.item.filter.ModItemFilter;
import crazypants.enderio.conduit.item.filter.PowerItemFilter;
import crazypants.enderio.conduit.liquid.AbstractEnderLiquidConduit;
import crazypants.enderio.conduit.liquid.FluidFilter;
import crazypants.enderio.conduit.oc.IOCConduit;
import crazypants.enderio.conduit.packet.ConTypeEnum;
import crazypants.enderio.conduit.packet.PacketConnectionMode;
import crazypants.enderio.conduit.packet.PacketExtractMode;
import crazypants.enderio.conduit.packet.PacketItemConduitFilter;
import crazypants.enderio.conduit.packet.PacketOCConduitSignalColor;
import crazypants.enderio.conduit.packet.PacketRedstoneConduitOutputStrength;
import crazypants.enderio.conduit.packet.PacketRedstoneConduitSignalColor;
import crazypants.enderio.conduit.packet.PacketRoundRobinMode;
import crazypants.enderio.conduit.redstone.IInsulatedRedstoneConduit;
import crazypants.enderio.machine.RedstoneControlMode;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.server.PortalContainerSession;
import dev.immersiveportals.classic.server.PortalInteraction.Target;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

public class ConduitPackets {

    private enum Action {

        SLOTS(PacketSlotVisibility.class),
        CONNECTION(PacketConnectionMode.class),
        EXTRACTION(PacketExtractMode.class),
        ROUND_ROBIN(PacketRoundRobinMode.class),
        REDSTONE(PacketRedstoneConduitSignalColor.class),
        STRENGTH(PacketRedstoneConduitOutputStrength.class),
        COMPUTER(PacketOCConduitSignalColor.class),
        FLUID_CHANNEL(PacketFluidChannel.class),
        FLUID_FILTER(PacketFluidFilter.class),
        ITEMS(PacketItemConduitFilter.class),
        MOD_FILTER(PacketModItemFilter.class),
        SNAPSHOT(PacketExistingItemFilterSnapshot.class);

        private static final Action[] ACTIONS = values();
        private static final ConTypeEnum[] TYPES = ConTypeEnum.values();
        private final Class<? extends IMessage> packet;

        private Action(Class<? extends IMessage> packet) {
            this.packet = packet;
        }
    }

    private ConduitPackets() {}

    @SideOnly(Side.CLIENT)
    @Optional.Method(modid = Mods.Id.ENDER_IO)
    public static void send(ExternalConnectionContainer menu, IMessage packet) {
        for (var action : Action.ACTIONS) {
            if (packet.getClass() != action.packet) continue;
            var data = Unpooled.buffer(64);
            try {
                if (action == Action.ITEMS) {
                    var tile = menu.getTileEntity();
                    var items = ((IConduitBundle) tile).getConduit(IItemConduit.class);
                    if (items == null) return;
                    var side = menu.getDirection();
                    data.writeInt(tile.xCoord)
                        .writeInt(tile.yCoord)
                        .writeInt(tile.zCoord)
                        .writeShort(ConTypeEnum.ITEM.ordinal())
                        .writeShort(side.ordinal())
                        .writeBoolean(items.isSelfFeedEnabled(side))
                        .writeBoolean(items.isRoundRobinEnabled(side))
                        .writeInt(items.getOutputPriority(side))
                        .writeShort(
                            items.getInputColor(side)
                                .ordinal())
                        .writeShort(
                            items.getOutputColor(side)
                                .ordinal());
                    writeFilter(data, items.getInputFilter(side));
                    writeFilter(data, items.getOutputFilter(side));
                } else {
                    if (action == Action.SLOTS) data.writeByte(
                        menu.getDirection()
                            .ordinal());
                    packet.toBytes(data);
                }
                PortalTileView.sendWidget(menu, action.ordinal(), data);
            } finally {
                data.release();
            }
            return;
        }
    }

    /*
     * Inventory snapshots belong to the server. Editing flags does not resend a copy of every stored item.
     */
    @SideOnly(Side.CLIENT)
    @Optional.Method(modid = Mods.Id.ENDER_IO)
    private static void writeFilter(ByteBuf out, IItemFilter filter) {
        if (filter == null) {
            ByteBufUtils.writeTag(out, null);
            return;
        }
        var settings = new NBTTagCompound();
        if (filter instanceof ExistingItemFilter existing) {
            settings.setBoolean("matchMeta", existing.isMatchMeta());
            settings.setBoolean("matchNBT", existing.isMatchNBT());
            settings.setBoolean("useOreDict", existing.isUseOreDict());
            settings.setBoolean("sticky", existing.isSticky());
            settings.setBoolean("blacklist", existing.isBlacklist());
        } else filter.writeToNBT(settings);
        settings.setString(
            "filterClass",
            filter.getClass()
                .getName());
        ByteBufUtils.writeTag(out, settings);
    }

    @Optional.Method(modid = Mods.Id.ENDER_IO)
    public static boolean apply(EntityPlayer player, Container menu, int widget, byte[] payload) {
        if (!(player instanceof EntityPlayerMP server) || !(menu instanceof ExternalConnectionContainer window)
            || player.openContainer != window
            || !PortalContainerSession.acting(server)
            || widget < 0
            || widget >= Action.ACTIONS.length) return false;
        var target = PortalContainerSession.currentTarget();
        var tile = window.getTileEntity();
        if (target == null || target.tile() != tile || !(tile instanceof IConduitBundle bundle)) return false;
        var side = window.getDirection();
        var action = Action.ACTIONS[widget];
        if (action == Action.SLOTS) {
            if (payload.length != 2 || payload[0] != side.ordinal() || (payload[1] & ~3) != 0) return false;
            window.setInoutSlotsVisible((payload[1] & 1) != 0, (payload[1] & 2) != 0);
            return true;
        }
        var data = Unpooled.wrappedBuffer(payload);
        try {
            if (!data.isReadable(16) || data.readInt() != tile.xCoord
                || data.readInt() != tile.yCoord
                || data.readInt() != tile.zCoord) return false;
            int type = data.readUnsignedShort();
            if (type >= Action.TYPES.length || data.readUnsignedShort() != side.ordinal()) return false;
            var conduit = bundle.getConduit(Action.TYPES[type].getBaseType());
            if (conduit == null
                || !conduit.containsExternalConnection(side) && !conduit.canConnectToExternal(side, true)) return false;
            if (!edit(action, target, conduit, side, data)) return false;
            tile.markDirty();
            target.world()
                .markBlockForUpdate(tile.xCoord, tile.yCoord, tile.zCoord);
            return true;
        } finally {
            data.release();
        }
    }

    @Optional.Method(modid = Mods.Id.ENDER_IO)
    private static boolean edit(Action action, Target target, IConduit conduit, ForgeDirection side, ByteBuf data) {
        int length = data.readableBytes();
        switch (action) {
            case CONNECTION -> {
                if (length != 2) return false;
                int mode = data.readUnsignedShort();
                if (mode >= ConnectionMode.VALUES.length || ConnectionMode.VALUES[mode] == ConnectionMode.NOT_SET)
                    return false;
                if (conduit instanceof IInsulatedRedstoneConduit signal)
                    signal.forceConnectionMode(side, ConnectionMode.VALUES[mode]);
                else conduit.setConnectionMode(side, ConnectionMode.VALUES[mode]);
            }
            case EXTRACTION -> {
                if (length != 4 || !(conduit instanceof IExtractor extractor)) return false;
                int mode = data.readUnsignedShort();
                int color = data.readUnsignedShort();
                if (mode >= RedstoneControlMode.VALUES.length || color >= DyeColor.VALUES.length) return false;
                extractor.setExtractionRedstoneMode(RedstoneControlMode.VALUES[mode], side);
                extractor.setExtractionSignalColor(side, DyeColor.VALUES[color]);
            }
            case REDSTONE, COMPUTER -> {
                if (length != 2) return false;
                int color = data.readUnsignedShort();
                if (color >= DyeColor.VALUES.length) return false;
                if (action == Action.REDSTONE && conduit instanceof IInsulatedRedstoneConduit signal)
                    signal.setSignalColor(side, DyeColor.VALUES[color]);
                else if (action == Action.COMPUTER && conduit instanceof IOCConduit computer)
                    computer.setSignalColor(side, DyeColor.VALUES[color]);
                else return false;
            }
            case STRENGTH -> {
                if (length != 1 || !(conduit instanceof IInsulatedRedstoneConduit signal)) return false;
                signal.setOutputStrength(side, data.readBoolean());
            }
            case ROUND_ROBIN -> {
                if (length != 1 || !(conduit instanceof AbstractEnderLiquidConduit fluid)) return false;
                fluid.setRoundRobin(side, data.readBoolean());
            }
            case FLUID_CHANNEL -> {
                if (length != 3 || !(conduit instanceof AbstractEnderLiquidConduit fluid)) return false;
                boolean input = data.readBoolean();
                int color = data.readUnsignedShort();
                if (color >= DyeColor.VALUES.length) return false;
                if (input) fluid.setInputColor(side, DyeColor.VALUES[color]);
                else fluid.setOutputColor(side, DyeColor.VALUES[color]);
            }
            case FLUID_FILTER -> {
                if (length < 3 || !(conduit instanceof AbstractEnderLiquidConduit fluid)) return false;
                boolean input = data.readBoolean();
                var tag = ByteBufUtils.readTag(data);
                if (tag == null || data.isReadable() || tag.hasKey("fluidFilter")) return false;
                var filter = new FluidFilter();
                var slots = tag.getTagList("fluidStackFilter", Constants.NBT.TAG_COMPOUND);
                if (slots.tagCount() > filter.size()) return false;
                for (int i = 0; i < slots.tagCount(); i++) {
                    int index = slots.getCompoundTagAt(i)
                        .getInteger("index");
                    if (index < 0 || index >= filter.size()) return false;
                }
                filter.readFromNBT(tag);
                fluid.setFilter(side, filter, input);
            }
            case ITEMS -> {
                return conduit instanceof IItemConduit items && items(items, side, data);
            }
            case MOD_FILTER, SNAPSHOT -> {
                return conduit instanceof IItemConduit items && filter(action, target, items, side, data);
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    @Optional.Method(modid = Mods.Id.ENDER_IO)
    private static boolean items(IItemConduit items, ForgeDirection side, ByteBuf data) {
        if (!data.isReadable(14)) return false;
        boolean loop = data.readBoolean();
        boolean robin = data.readBoolean();
        int priority = data.readInt();
        int in = data.readUnsignedShort(), out = data.readUnsignedShort();
        if (in >= DyeColor.VALUES.length || out >= DyeColor.VALUES.length) return false;
        var input = ByteBufUtils.readTag(data);
        var output = ByteBufUtils.readTag(data);
        if (data.isReadable() || !matches(items.getInputFilter(side), input)
            || !matches(items.getOutputFilter(side), output)) return false;
        items.setSelfFeedEnabled(side, loop);
        items.setRoundRobinEnabled(side, robin);
        items.setOutputPriority(side, priority);
        items.setInputColor(side, DyeColor.VALUES[in]);
        items.setOutputColor(side, DyeColor.VALUES[out]);
        if (input != null) update(items, side, true, input);
        if (output != null) update(items, side, false, output);
        return true;
    }

    /*
     * Only the installed upgrade selects the decoder and capacity. Never load a class named by the client.
     */
    @Optional.Method(modid = Mods.Id.ENDER_IO)
    private static boolean matches(IItemFilter filter, NBTTagCompound tag) {
        if (filter == null || tag == null) return filter == null && tag == null;
        if (!filter.getClass()
            .getName()
            .equals(tag.getString("filterClass"))) return false;
        if (filter instanceof ItemFilter inventory) return tag.getInteger("numItems") == inventory.getSizeInventory()
            && tag.getBoolean("isAdvanced") == inventory.isAdvanced()
            && (tag.getByte("fuzzyMode") & 255) < FuzzyMode.values().length;
        if (filter instanceof PowerItemFilter)
            return (tag.getByte("mode") & 255) < PowerItemFilter.CmpMode.values().length && tag.getShort("level") >= 0
                && tag.getShort("level") <= PowerItemFilter.MAX_LEVEL;
        return !tag.hasKey("snapshot");
    }

    @Optional.Method(modid = Mods.Id.ENDER_IO)
    private static void update(IItemConduit items, ForgeDirection side, boolean input, NBTTagCompound settings) {
        var filter = input ? items.getInputFilter(side) : items.getOutputFilter(side);
        var snapshot = filter instanceof ExistingItemFilter current ? current.getSnapshot() : null;
        filter.readFromNBT(settings);
        if (filter instanceof ExistingItemFilter current) current.setSnapshot(snapshot);
        store(items, side, input, filter);
    }

    @Optional.Method(modid = Mods.Id.ENDER_IO)
    private static boolean filter(Action action, Target target, IItemConduit items, ForgeDirection side, ByteBuf data) {
        if (!data.isReadable(2)) return false;
        boolean input = data.readBoolean();
        var filter = input ? items.getInputFilter(side) : items.getOutputFilter(side);
        if (action == Action.MOD_FILTER && filter instanceof ModItemFilter mods) {
            if (!data.isReadable(5)) return false;
            int index = data.readInt();
            String name = data.readBoolean() ? null : ByteBufUtils.readUTF8String(data);
            if (data.isReadable() || index < -1 || index >= 3 || name != null && name.length() > 128) return false;
            if (index == -1) mods.setBlacklist("1".equals(name));
            else mods.setMod(index, name);
        } else if (action == Action.SNAPSHOT && filter instanceof ExistingItemFilter existing) {
            if (data.readableBytes() != 1) return false;
            int opcode = data.readUnsignedByte();
            if (opcode >= Opcode.values().length) return false;
            switch (Opcode.fromOrdinal(opcode)) {
                case CLEAR -> existing.setSnapshot((List<ItemStack>) null);
                case SET_BLACK -> existing.setBlacklist(true);
                case UNSET_BLACK -> existing.setBlacklist(false);
                case SET, MERGE -> {
                    var tile = target.tile();
                    if (!(items.getNetwork() instanceof ItemConduitNetwork network) || !Protection.allowUse(
                        target.player(),
                        target.world(),
                        tile.xCoord + side.offsetX,
                        tile.yCoord + side.offsetY,
                        tile.zCoord + side.offsetZ)) return false;
                    var inventory = network.getInventory(items, side);
                    if (inventory == null) return false;
                    inventory.updateInventory();
                    if (inventory.getInventory() == null) return false;
                    if (opcode == Opcode.SET.ordinal()) existing.setSnapshot(inventory);
                    else existing.mergeSnapshot(inventory);
                }
            }
        } else return false;
        store(items, side, input, filter);
        return true;
    }

    @Optional.Method(modid = Mods.Id.ENDER_IO)
    private static void store(IItemConduit items, ForgeDirection side, boolean input, IItemFilter filter) {
        if (input) items.setInputFilter(side, filter);
        else items.setOutputFilter(side, filter);
        FilterRegister
            .writeFilterToStack(filter, input ? items.getInputFilterUpgrade(side) : items.getOutputFilterUpgrade(side));
    }
}
