package dev.immersiveportals.classic.compat;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;

import org.joml.Vector3i;

import cpw.mods.fml.common.ModContainer;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.portal.MenuTile;
import gcewing.sg.SGAddressing;
import gcewing.sg.SGCraft;
import gcewing.sg.SGState;
import gcewing.sg.guis.DHDTE;
import gcewing.sg.guis.SGGui;
import gcewing.sg.guis.containers.BaseContainer;
import gcewing.sg.guis.containers.DHDFuelContainer;
import gcewing.sg.guis.containers.PowerContainer;
import gcewing.sg.guis.containers.SGBaseContainer;
import gcewing.sg.tileentities.PowerTE;
import gcewing.sg.tileentities.SGBaseTE;

public class SgMenus extends FmlMenu {

    public static final int EDIT = 1;
    public static final int DIAL = 2;
    private final SGGui screen;
    private SGBaseTE linked;
    private String address;
    private int chevrons;

    private SgMenus(ModContainer mod, SGGui screen, TileEntity tile) {
        super(mod, screen.ordinal(), tile);
        this.screen = screen;
    }

    public static FmlMenu createMenu(ModContainer mod, int gui, TileEntity tile) {
        if (tile instanceof DHDTE && gui == SGGui.SGController.ordinal())
            return new SgMenus(mod, SGGui.SGController, tile);
        if (tile instanceof DHDTE && gui == SGGui.DHDFuel.ordinal()) return new SgMenus(mod, SGGui.DHDFuel, tile);
        if (tile instanceof SGBaseTE && gui == SGGui.SGBase.ordinal()) return new SgMenus(mod, SGGui.SGBase, tile);
        if (tile instanceof PowerTE && gui == SGGui.PowerUnit.ordinal()) return new SgMenus(mod, SGGui.PowerUnit, tile);
        return null;
    }

    @Override
    public Container clientOnlyContainer() {
        return screen == SGGui.SGController && linked != null && validAddress(address, linked) ? new BaseContainer(0, 0)
            : null;
    }

    @Override
    public boolean sendDescription() {
        return screen == SGGui.SGBase;
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        var tile = super.owner(menu, player);
        if (tile == null) return null;
        boolean matches = switch (screen) {
            case SGController -> menu.getClass() == BaseContainer.class && menu.inventorySlots.isEmpty();
            case DHDFuel -> menu instanceof DHDFuelContainer && !menu.inventorySlots.isEmpty()
                && menu.getSlot(0).inventory == tile;
            case SGBase -> menu instanceof SGBaseContainer && !menu.inventorySlots.isEmpty()
                && menu.getSlot(0).inventory == tile;
            case PowerUnit -> menu instanceof PowerContainer power && power.te == tile;
            default -> false;
        };
        return matches ? tile : null;
    }

    @Override
    public boolean allowed(EntityPlayerMP player, TileEntity tile, int side) {
        if (tile instanceof SGBaseTE gate) return gate.isMerged;
        if (screen != SGGui.SGController) return true;
        if (!(tile instanceof DHDTE controller) || !controller.isLinkedToStargate
            || !(tile.getWorldObj() instanceof WorldServer world)) return false;
        var pos = controller.linkedPos;
        if (pos == null || !(new Cell(world, pos.x, pos.y, pos.z).tile() instanceof SGBaseTE gate)
            || !gate.isMerged
            || !gate.isLinkedToController
            || linked != null && gate != linked
            || gate.linkedPos == null
            || gate.linkedPos.x != tile.xCoord
            || gate.linkedPos.y != tile.yCoord
            || gate.linkedPos.z != tile.zCoord
            || !Protection.allowUse(player, world, pos.x, pos.y, pos.z)
            || !Protection.allowEdit(player, world, pos.x, pos.y, pos.z)
            || !Protection.allowItem(player, world, pos.x, pos.z)) return false;
        if (linked == null) {
            linked = gate;
            address = controller.enteredAddress;
            chevrons = gate.getNumChevrons();
        }
        return chevrons == gate.getNumChevrons() && validAddress(address, gate)
            && address.equals(controller.enteredAddress);
    }

    private static boolean validAddress(String text, SGBaseTE gate) {
        if (text == null || text.length() > gate.getNumChevrons()) return false;
        for (int i = 0; i < text.length(); i++) {
            if (SGAddressing.charToSymbol(text.charAt(i)) < 0) return false;
        }
        return true;
    }

    @Override
    public byte[] describe(TileEntity tile) {
        if (screen == SGGui.SGController) {
            var data = ByteBuffer.allocate(24);
            data.putInt(linked.xCoord)
                .putInt(linked.yCoord)
                .putInt(linked.zCoord);
            data.put((byte) linked.getBlockMetadata())
                .put((byte) linked.state.ordinal());
            data.put((byte) (linked.hasChevronUpgrade ? 1 : 0));
            data.put(address.getBytes(StandardCharsets.US_ASCII));
            return Arrays.copyOf(data.array(), data.position());
        }
        if (tile instanceof DHDTE dhd) return ByteBuffer.allocate(8)
            .putDouble(dhd.energyInBuffer)
            .array();
        if (tile instanceof PowerTE power) return ByteBuffer.allocate(8)
            .putDouble(power.energyBuffer)
            .array();
        return super.describe(tile);
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void update(TileEntity tile, byte[] state) {
        if (screen == SGGui.SGBase) return;
        var data = ByteBuffer.wrap(state);
        if (screen == SGGui.SGController) {
            if (state.length < 15 || state.length > 24) throw new IllegalArgumentException("Invalid dialer data");
            var world = (MenuWorld) tile.getWorldObj();
            var pos = new Vector3i(data.getInt(), data.getInt(), data.getInt());
            var companion = new MenuTile(
                world.provider.dimensionId,
                pos.x,
                pos.y,
                pos.z,
                SGCraft.sgBaseBlock,
                data.get());
            var gate = (SGBaseTE) world.link(companion);
            gate.isMerged = true;
            gate.state = SGState.valueOf(data.get());
            gate.hasChevronUpgrade = data.get() != 0;
            var dhd = (DHDTE) tile;
            dhd.linkedPos = pos;
            dhd.isLinkedToStargate = true;
            // Later updates may acknowledge only a prefix of input already typed in the native GUI.
            if (linked == null) {
                var initial = new String(state, data.position(), data.remaining(), StandardCharsets.US_ASCII);
                if (!validAddress(initial, gate)) throw new IllegalArgumentException("Invalid dialer address");
                dhd.enteredAddress = initial;
            }
            linked = gate;
        } else {
            if (state.length != 8) throw new IllegalArgumentException("Invalid power gauge data");
            if (tile instanceof DHDTE dhd) dhd.energyInBuffer = data.getDouble();
            if (tile instanceof PowerTE power) power.energyBuffer = data.getDouble();
        }
    }

    @Override
    public boolean configure(EntityPlayerMP player, TileEntity tile, int key, int value, String text) {
        if (screen != SGGui.SGController || !(tile instanceof DHDTE dhd)
            || linked == null
            || value != 0
            || !allowed(player, tile, 0)
            || !validAddress(text, linked)) return false;
        if (key == EDIT) {
            boolean append = text.length() == address.length() + 1 && text.startsWith(address);
            boolean erase = text.length() + 1 == address.length() && address.startsWith(text);
            if (!text.isEmpty() && (linked.state != SGState.Idle || !append && !erase)) return false;
            dhd.setEnteredAddress(text);
            address = text;
            return true;
        }
        if (key != DIAL || (linked.state == SGState.Idle ? !text.equals(address) : !text.isEmpty())) return false;
        linked.connectOrDisconnect(text, player);
        return true;
    }
}
