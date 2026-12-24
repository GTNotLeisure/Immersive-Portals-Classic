package dev.immersiveportals.classic.compat;

import java.util.Arrays;
import java.util.function.BooleanSupplier;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.ISidedInventory;
import net.minecraft.inventory.Slot;
import net.minecraft.network.play.server.S35PacketUpdateTileEntity;
import net.minecraft.tileentity.TileEntity;

import cpw.mods.fml.common.ModContainer;
import dev.immersiveportals.classic.mixins.early.AccessorPortalTileDescription;
import tconstruct.tools.ToolProxyCommon;
import tconstruct.tools.gui.ChestSlot;
import tconstruct.tools.inventory.CraftingStationContainer;
import tconstruct.tools.logic.CraftingStationLogic;

public class CraftingStationMenu extends LinkedInventoryMenu {

    public static final int DUMP = 0;
    private final CraftingStationLogic station;

    private CraftingStationMenu(ModContainer mod, int gui, CraftingStationLogic station) {
        super(mod, gui, station);
        this.station = station;
    }

    protected static boolean supports(int gui, TileEntity tile) {
        return gui == ToolProxyCommon.craftingStationID && tile instanceof CraftingStationLogic;
    }

    protected static FmlMenu createMenu(ModContainer mod, int gui, TileEntity tile) {
        if (gui != ToolProxyCommon.craftingStationID) return new FmlMenu(mod, gui, tile);
        return tile instanceof CraftingStationLogic station ? new CraftingStationMenu(mod, gui, station) : null;
    }

    public boolean selecting(Object host) {
        return station == host;
    }

    public boolean candidate(EntityPlayerMP player, IInventory inventory, BooleanSupplier nativeCheck) {
        return inventory instanceof TileEntity tile && select(player, tile, nativeCheck);
    }

    public void bind(EntityPlayerMP player, S35PacketUpdateTileEntity packet) {
        var refs = station.getInventories();
        var children = new TileEntity[refs.length];
        for (int i = 0; i < refs.length; i++) {
            if (refs[i] == null) continue;
            if (!(refs[i].get() instanceof TileEntity tile)) return;
            children[i] = tile;
        }
        capture(player, children, packet);
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        if (!(menu instanceof CraftingStationContainer crafting) || crafting.logic != station
            || station.invColumns <= 0) return null;
        if (player instanceof EntityPlayerMP) {
            if (layout() == null) return null;
            var live = station.getInventories();
            if (live.length != crafting.inventories.length) return null;
            for (int i = 0; i < live.length; i++) {
                var ref = crafting.inventories[i];
                var current = live[i] == null ? null : live[i].get();
                if (!matches(i, current) || (ref == null ? null : ref.get()) != current) return null;
            }
        }
        return super.owner(menu, player);
    }

    @Override
    protected boolean linked(Slot slot) {
        if (!(slot instanceof ChestSlot chest)) return false;
        int index = chest.getVisualIndex();
        var slots = station.getFirstInventorySlots();
        if (index < slots.length)
            return chest.inventory == station.getFirstInventory() && chest.getSlotIndex() == slots[index];
        index -= slots.length;
        slots = station.getSecondInventorySlots();
        return index < slots.length && chest.inventory == station.getSecondInventory()
            && chest.getSlotIndex() == slots[index];
    }

    @Override
    public boolean usable(EntityPlayerMP player, TileEntity tile) {
        if (!super.usable(player, tile)) return false;
        if (layout() == null) return true;
        var data = ((AccessorPortalTileDescription) layout()).ipclassic$description();
        return station.chestDirection.ordinal() == data.getInteger("ChestDirection")
            && station.doubleFirst == data.getBoolean("DoubleFirst")
            && accessible(station.getFirstInventory(), station.getFirstInventorySlots())
            && accessible(station.getSecondInventory(), station.getSecondInventorySlots());
    }

    private boolean accessible(IInventory inventory, int[] slots) {
        return !(inventory instanceof ISidedInventory sided) || Arrays.equals(
            slots,
            sided.getAccessibleSlotsFromSide(
                station.chestDirection.getOpposite()
                    .ordinal()));
    }

    @Override
    public boolean configure(EntityPlayerMP player, TileEntity tile, int key, int value, String text) {
        if (key != DUMP || value != 0
            || !text.isEmpty()
            || tile != station
            || !(player.openContainer instanceof CraftingStationContainer menu)
            || menu.logic != station) return false;
        menu.dumpCraftingGrid();
        return true;
    }
}
