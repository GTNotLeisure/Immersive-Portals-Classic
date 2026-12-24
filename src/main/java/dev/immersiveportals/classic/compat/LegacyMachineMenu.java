package dev.immersiveportals.classic.compat;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Map;
import java.util.function.BooleanSupplier;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizons.modularui.common.internal.wrapper.ModularUIContainer;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.MachineMenus.Host;
import dev.immersiveportals.classic.mixins.late.AccessorPortalLegacyMachine;
import dev.immersiveportals.classic.portal.TileMenuAdapter;
import dev.immersiveportals.classic.server.PortalContainerSession;
import dev.immersiveportals.classic.server.PortalInteraction.Target;
import dev.immersiveportals.classic.server.PortalTileMenus;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;

public class LegacyMachineMenu extends LegacyTileMenu {

    private static final int BASE_BYTES = 4;
    private static final int COVERED_BYTES = BASE_BYTES + Long.BYTES;
    private final BaseMetaTileEntity host;
    private final GtMenuCovers covers;
    private boolean checkedLayout;
    private final IMetaTileEntity controller;
    private final int variant;
    private final ForgeDirection facing;
    private final byte[] state;

    private LegacyMachineMenu(int id, BaseMetaTileEntity host, byte update, GtMenuCovers covers) {
        super(id, host);
        this.host = host;
        controller = host.getMetaTileEntity();
        variant = host.getMetaTileID();
        facing = host.getFrontFacing();
        this.covers = covers;
        state = ByteBuffer.allocate(covers == null ? BASE_BYTES : COVERED_BYTES)
            .putShort((short) variant)
            .put((byte) facing.ordinal())
            .put(update)
            .array();
    }

    protected static int defaultId() {
        var info = AccessorPortalLegacyMachine.ipclassic$defaultUI();
        return info instanceof Registered registration ? registration.ipclassic$id() : -1;
    }

    @Override
    public boolean nativeUI(Object info) {
        return info == AccessorPortalLegacyMachine.ipclassic$defaultUI();
    }

    public static boolean activate(Target target, BooleanSupplier nativeClick) {
        int id = defaultId();
        var covers = Mods.machineCoverMenus() ? GtMenuCovers.capture(target) : null;
        if (id < 0 || !(target.tile() instanceof BaseMetaTileEntity tile)
            || !MachineMenus.available(tile, covers)
            || !tile.useModularUI()
            || PortalMachineFactory.modular(tile.getMetaTileEntity())) return false;
        byte update = (byte) (tile.getMetaTileEntity()
            .getUpdateData() & 0x7F);
        return PortalTileMenus.activate(target, new LegacyMachineMenu(id, tile, update, covers), nativeClick);
    }

    public static boolean suppressTabs(Object host) {
        if (!(host instanceof BaseMetaTileEntity tile) || tile.getWorldObj() == null) return false;
        var adapter = tile.getWorldObj().isRemote ? clientOpening() : PortalTileMenus.opening();
        if (!(adapter instanceof LegacyMachineMenu menu) || menu.host != tile || menu.covers == null) return false;
        menu.covers.suppressTabs();
        return true;
    }

    @SideOnly(Side.CLIENT)
    private static TileMenuAdapter clientOpening() {
        return PortalTileView.opening();
    }

    public boolean opening(EntityPlayerMP player, Object machine) {
        var target = PortalContainerSession.currentTarget();
        return target != null && target.player() == player
            && target.tile() == host
            && player.openContainer == player.inventoryContainer
            && machine == controller
            && accepts(target.block(), host)
            && host.isUseableByPlayer(player);
    }

    public static LegacyMachineMenu client(int gui, TileEntity tile, byte[] state) {
        boolean covered = state.length == COVERED_BYTES && Mods.machineCoverMenus();
        if (gui < 0 || gui != defaultId()
            || state.length != BASE_BYTES && !covered
            || !(tile instanceof BaseMetaTileEntity host)
            || !(tile instanceof Host initializer)
            || host.getWorldObj() == null
            || !host.getWorldObj().isRemote
            || !MachineMenus.gregTech(host.getBlockType())) return null;
        int variant = (state[0] & 255) << 8 | state[1] & 255;
        var facing = ForgeDirection.getOrientation(state[2] & 255);
        if (variant < 1 || variant > Short.MAX_VALUE || facing == ForgeDirection.UNKNOWN || state[3] < 0) return null;
        initializer.ipclassic$initialize(variant, facing);
        if (host.getMetaTileID() != variant || host.getFrontFacing() != facing || !host.canAccessData()) return null;
        host.getMetaTileEntity()
            .onValueUpdate(state[3]);
        var covers = covered ? GtMenuCovers.client(
            ByteBuffer.wrap(state)
                .getLong(BASE_BYTES))
            : null;
        var menu = new LegacyMachineMenu(gui, host, state[3], covers);
        if (covered) System.arraycopy(state, BASE_BYTES, menu.state, BASE_BYTES, Long.BYTES);
        return menu.accepts(host.getBlockType(), host) ? menu : null;
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        var owner = super.owner(menu, player);
        if (owner == null || covers == null || checkedLayout) return owner;
        if (!covers.standard()) return null;
        var main = ((ModularUIContainer) menu).getContext()
            .getMainWindow();
        long layout = MenuLayout.signature(menu, "", main.syncedWidgets, Map.of());
        if (host.getWorldObj().isRemote) {
            if (!covers.accepts(layout)) return null;
        } else ByteBuffer.wrap(state)
            .putLong(BASE_BYTES, layout);
        checkedLayout = true;
        return owner;
    }

    @Override
    public boolean accepts(Block block, TileEntity tile) {
        return tile == host && super.accepts(block, tile)
            && MachineMenus.available(host, covers)
            && host.getMetaTileEntity() == controller
            && host.getMetaTileID() == variant
            && host.getFrontFacing() == facing
            && host.useModularUI()
            && !PortalMachineFactory.modular(controller)
            && guiId(block) == defaultId();
    }

    /*
     * GT exposes its controller as the source inventory of some widgets. The host checks access for it.
     */
    @Override
    protected boolean owns(IInventory inventory) {
        return inventory == controller || super.owns(inventory);
    }

    @Override
    public int orientation(TileEntity tile) {
        return facing.ordinal();
    }

    @Override
    public boolean sendDescription() {
        return false;
    }

    @Override
    public byte[] describe(TileEntity tile) {
        return state;
    }

    @Override
    public void update(TileEntity tile, byte[] data) {
        if (tile != host || !Arrays.equals(data, state)) throw new IllegalStateException("Changed machine descriptor");
    }
}
