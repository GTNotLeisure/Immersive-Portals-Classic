package dev.immersiveportals.classic.compat;

import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChatAllowedCharacters;

import com.brandon3055.draconicevolution.client.gui.GuiHandler;
import com.brandon3055.draconicevolution.common.container.ContainerDraconiumChest;
import com.brandon3055.draconicevolution.common.container.ContainerPlayerDetector;
import com.brandon3055.draconicevolution.common.network.ButtonPacket;
import com.brandon3055.draconicevolution.common.network.PlayerDetectorButtonPacket;
import com.brandon3055.draconicevolution.common.network.PlayerDetectorStringPacket;
import com.brandon3055.draconicevolution.common.tileentities.TileDraconiumChest;
import com.brandon3055.draconicevolution.common.tileentities.TilePlayerDetectorAdvanced;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.net.TileMenuAction;
import dev.immersiveportals.classic.server.PortalInteraction.Target;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

public class DraconicMenu extends FmlMenu {

    private static final int MAX_NAME = 40;
    private byte[] state;

    private DraconicMenu(ModContainer mod, int gui, TileEntity tile) {
        super(mod, gui, tile);
    }

    protected static FmlMenu createMenu(ModContainer mod, int gui, TileEntity tile) {
        return switch (gui) {
            case GuiHandler.GUIID_DRACONIC_CHEST -> tile instanceof TileDraconiumChest
                ? new DraconicMenu(mod, gui, tile)
                : null;
            case GuiHandler.GUIID_PLAYERDETECTOR -> tile instanceof TilePlayerDetectorAdvanced
                ? new DraconicMenu(mod, gui, tile)
                : null;
            default -> new FmlMenu(mod, gui, tile);
        };
    }

    private static TileEntity attached(Container menu) {
        if (menu instanceof ContainerDraconiumChest chest) return chest.getTile();
        return menu instanceof ContainerPlayerDetector detector ? detector.getDetector() : null;
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        return attached(menu) == target ? super.owner(menu, player) : null;
    }

    @Override
    public byte[] describe(TileEntity tile) {
        if (!(tile instanceof TilePlayerDetectorAdvanced detector)) return super.describe(tile);
        byte mode = (byte) (detector.isInWhiteListMode ? 1 : 0);
        byte inverted = (byte) (detector.isOutputInverted ? 1 : 0);
        if (state == null || state[0] != detector.range || state[1] != mode || state[2] != inverted)
            state = new byte[] { (byte) detector.range, mode, inverted };
        return state;
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void update(TileEntity tile, byte[] state) {
        if (!(tile instanceof TilePlayerDetectorAdvanced detector)) return;
        if (state.length != 3) throw new IllegalArgumentException("Invalid detector display");
        detector.range = state[0];
        detector.isInWhiteListMode = state[1] != 0;
        detector.isOutputInverted = state[2] != 0;
    }

    public static boolean accepts(Container menu, IMessage packet) {
        return menu instanceof ContainerDraconiumChest && packet instanceof ButtonPacket
            || menu instanceof ContainerPlayerDetector
                && (packet instanceof PlayerDetectorButtonPacket || packet instanceof PlayerDetectorStringPacket);
    }

    private static void encode(IMessage packet, Consumer<ByteBuf> action) {
        var data = Unpooled.buffer(16);
        try {
            packet.toBytes(data);
            if (data.readableBytes() <= TileMenuAction.MAX_PAYLOAD) action.accept(data);
        } finally {
            data.release();
        }
    }

    @SideOnly(Side.CLIENT)
    public static boolean send(Container menu, IMessage packet) {
        var tile = attached(menu);
        if (tile == null || !(tile.getWorldObj() instanceof MenuWorld)) return false;
        if (accepts(menu, packet) && PortalTileView.adapter(tile) instanceof DraconicMenu) encode(packet, data -> {
            if (packet instanceof PlayerDetectorStringPacket) PortalTileView.sendPacket(data);
            else if (data.readableBytes() == 2)
                PortalTileView.configure(data.readUnsignedByte(), data.readUnsignedByte());
        });
        return true;
    }

    public static void request(Target target, IMessage packet) {
        var tile = target.tile();
        if (attached(target.player().openContainer) != tile) return;
        encode(packet, data -> {
            boolean changed = packet instanceof PlayerDetectorStringPacket ? name(tile, data)
                : data.readableBytes() == 2 && button(tile, data.readUnsignedByte(), data.readUnsignedByte());
            if (changed) tile.markDirty();
        });
    }

    @Override
    public boolean configure(EntityPlayerMP player, TileEntity tile, int key, int value, String text) {
        return tile == target && text.isEmpty() && attached(player.openContainer) == tile && button(tile, key, value);
    }

    @Override
    public boolean handlePacket(EntityPlayerMP player, TileEntity tile, byte[] payload) {
        if (tile != target || attached(player.openContainer) != tile) return false;
        var data = Unpooled.wrappedBuffer(payload);
        try {
            return name(tile, data);
        } finally {
            data.release();
        }
    }

    private static boolean button(TileEntity tile, int key, int value) {
        if (tile instanceof TileDraconiumChest chest && value == 0) {
            if (key >= ButtonPacket.ID_DRACONIUMCHEST0 && key <= ButtonPacket.ID_DRACONIUMCHEST3)
                chest.setAutoFeed(key - ButtonPacket.ID_DRACONIUMCHEST0);
            else if (key == ButtonPacket.ID_DRACONIUMCHEST4) chest.lockOutputSlots = !chest.lockOutputSlots;
            else return false;
            return true;
        }
        if (!(tile instanceof TilePlayerDetectorAdvanced detector)) return false;
        if (key == 0 && value >= TilePlayerDetectorAdvanced.MINIMUM_RANGE
            && value <= TilePlayerDetectorAdvanced.MAXIMUM_RANGE) detector.range = value;
        else if (key == 1 && value <= 1) detector.isInWhiteListMode = value != 0;
        else if (key == 2 && value <= 1) detector.isOutputInverted = value != 0;
        else return false;
        return changed(detector);
    }

    /*
     * The native field holds 40 UTF-16 code units. The encoded length fits in one VarInt byte, even with surrogate
     * pairs.
     */
    private static boolean name(TileEntity tile, ByteBuf data) {
        if (!(tile instanceof TilePlayerDetectorAdvanced detector) || data.readableBytes() < 2) return false;
        int index = data.readUnsignedByte(), size = data.readUnsignedByte();
        if (index >= detector.names.length || size != data.readableBytes() || size > 3 * MAX_NAME) return false;
        try {
            var value = StandardCharsets.UTF_8.newDecoder()
                .decode(data.nioBuffer())
                .toString();
            if (value.length() > MAX_NAME) return false;
            for (int i = 0; i < value.length(); i++) {
                if (!ChatAllowedCharacters.isAllowedCharacter(value.charAt(i))) return false;
            }
            detector.names[index] = value;
            return changed(detector);
        } catch (CharacterCodingException invalid) {
            return false;
        }
    }

    private static boolean changed(TilePlayerDetectorAdvanced detector) {
        detector.getWorldObj()
            .markBlockForUpdate(detector.xCoord, detector.yCoord, detector.zCoord);
        return true;
    }
}
