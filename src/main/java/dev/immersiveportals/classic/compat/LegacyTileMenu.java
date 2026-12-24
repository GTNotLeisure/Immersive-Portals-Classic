package dev.immersiveportals.classic.compat;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.NoSuchElementException;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.network.PacketBuffer;
import net.minecraft.tileentity.TileEntity;

import com.gtnewhorizons.modularui.api.UIInfos;
import com.gtnewhorizons.modularui.api.screen.ITileWithModularUI;
import com.gtnewhorizons.modularui.api.screen.ModularUIContext;
import com.gtnewhorizons.modularui.api.screen.ModularUIContext.DataCodes;
import com.gtnewhorizons.modularui.common.internal.network.NetworkUtils;
import com.gtnewhorizons.modularui.common.internal.wrapper.ModularUIContainer;

import cpw.mods.fml.common.Optional;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.portal.TileMenuAdapter.NativeWidgets;
import dev.immersiveportals.classic.portal.TileMenuAdapter.Widgets;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import io.netty.buffer.Unpooled;

public class LegacyTileMenu extends FmlMenu implements Widgets {

    public interface Registered {

        int ipclassic$id();
    }

    public interface Context {

        void ipclassic$bind();

        boolean ipclassic$remote();
    }

    public interface Native extends NativeWidgets {

        void ipclassic$remember(TileEntity tile);
    }

    private static final ThreadLocal<ModularUIContext> RECEIVING = new ThreadLocal<>();
    private WeakReference<Container> window;

    protected LegacyTileMenu(int id, TileEntity tile) {
        super(Mods.ModularUI.container(), id, tile);
    }

    public static boolean standard(Object info) {
        return info == UIInfos.TILE_MODULAR_UI;
    }

    public static boolean tileFactory(int id) {
        return UIInfos.TILE_MODULAR_UI instanceof Registered tile && tile.ipclassic$id() == id
            || Mods.legacyMachineMenus() && machineFactory(id);
    }

    @Optional.Method(modid = Mods.Id.GREG_TECH)
    private static boolean machineFactory(int id) {
        return id == LegacyMachineMenu.defaultId();
    }

    public static Object identity(TileEntity tile) {
        return Mods.legacyMachineMenus() ? controller(tile) : tile;
    }

    @Optional.Method(modid = Mods.Id.GREG_TECH)
    private static Object controller(TileEntity tile) {
        return tile instanceof BaseMetaTileEntity host ? host.getMetaTileEntity() : tile;
    }

    public boolean nativeUI(Object info) {
        return standard(info);
    }

    public static boolean supports(Block block, TileEntity tile) {
        return tile instanceof ITileWithModularUI && !tile.isInvalid()
            && block == tile.getBlockType()
            && !MachineMenus.supported(block)
            && !GregTechTools.machine(block);
    }

    public static LegacyTileMenu create(int id, TileEntity tile) {
        if (id < 0 || !supports(tile.getBlockType(), tile)
            || !(UIInfos.TILE_MODULAR_UI instanceof Registered info)
            || id != info.ipclassic$id()) return null;
        return new LegacyTileMenu(id, tile);
    }

    @Override
    public TileEntity owner(Container menu, EntityPlayer player) {
        if (menu == null || menu.getClass() != ModularUIContainer.class
            || !accepts(target.getBlockType(), target)
            || super.owner(menu, player) != target) return null;
        var context = ((ModularUIContainer) menu).getContext();
        if (!(context instanceof Context binding) || context.getContainer() != menu
            || context.getPlayer() != player
            || context.clientOnly) return null;
        if (window == null) {
            binding.ipclassic$bind();
            window = new WeakReference<>(menu);
        }
        return window.get() == menu && binding.ipclassic$remote() ? target : null;
    }

    @Override
    public boolean handlePacket(EntityPlayerMP player, TileEntity tile, byte[] payload) {
        return false;
    }

    public static boolean receiving(Object context) {
        return RECEIVING.get() == context;
    }

    /*
     * The unscoped initialization may still be in flight when the first crossing binds the window.
     */
    @SideOnly(Side.CLIENT)
    public static void acknowledge(ModularUIContext context) {
        context.sendClientPacket(DataCodes.SYNC_INIT, null, context.getMainWindow(), NetworkUtils.EMPTY_PACKET);
    }

    @Override
    public boolean handleWidget(EntityPlayer player, Container menu, int widget, byte[] payload) {
        return window != null && window.get() == menu && receiveWidget(player, menu, widget, payload);
    }

    public static boolean receiveWidget(EntityPlayer player, Container menu, int widget, byte[] payload) {
        if (player.openContainer != menu || !(menu instanceof ModularUIContainer legacy) || RECEIVING.get() != null)
            return false;
        var context = legacy.getContext();
        if (context.getContainer() != menu || context.getPlayer() != player || context.clientOnly) return false;
        var data = new PacketBuffer(Unpooled.wrappedBuffer(payload));
        RECEIVING.set(context);
        try {
            if (player instanceof EntityPlayerMP) {
                if (!permits(context, widget, data)) return false;
                context.readClientPacket(data, widget);
            } else {
                if (!player.worldObj.isRemote) return false;
                receive(context, data, widget);
            }
            return true;
        } catch (IOException | IndexOutOfBoundsException | NoSuchElementException invalid) {
            return false;
        } finally {
            RECEIVING.remove();
            data.release();
        }
    }

    /*
     * Window zero owns the root. Children can acknowledge only existing windows.
     */
    private static boolean permits(ModularUIContext context, int widget, PacketBuffer data) {
        int start = data.readerIndex();
        int action = data.readVarIntFromBuffer();
        int id = data.readVarIntFromBuffer();
        if (!context.isWindowOpen(id)) return false;
        if (widget == DataCodes.INTERNAL_SYNC && (data.isReadable() || !(id == 0 ? action == DataCodes.SYNC_INIT
            : action == DataCodes.INIT_WINDOW || action == DataCodes.CLOSE_WINDOW))) return false;
        data.readerIndex(start);
        return true;
    }

    @SideOnly(Side.CLIENT)
    private static void receive(ModularUIContext context, PacketBuffer data, int widget) throws IOException {
        context.readServerPacket(data, widget);
    }
}
