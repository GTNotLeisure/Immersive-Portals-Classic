package dev.immersiveportals.classic.compat;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;

import com.cleanroommc.modularui.factory.GuiData;
import com.cleanroommc.modularui.factory.PosGuiData;
import com.cleanroommc.modularui.network.ModularNetwork;
import com.cleanroommc.modularui.screen.ModularContainer;
import com.cleanroommc.modularui.value.sync.ModularSyncManager;

import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.MachineMenus.GuardedSync;
import dev.immersiveportals.classic.mixins.late.AccessorPortalMachinePanel;
import dev.immersiveportals.classic.portal.PortalMenuView;
import dev.immersiveportals.classic.server.PortalContainerSession;

public class ModularMenus {

    public interface Factory {

        boolean ipclassic$opening(EntityPlayerMP player, GuiData data);
    }

    public interface Remote {

        TileEntity ipclassic$owner();

        void ipclassic$layout(ModularContainer menu);

        boolean ipclassic$current(EntityPlayer player);

        boolean ipclassic$valid(EntityPlayer player);
    }

    public interface Network {

        boolean ipclassic$active(ModularSyncManager manager);

        ModularSyncManager ipclassic$manager(int id);

        void ipclassic$discard(int id, ModularSyncManager manager);
    }

    private ModularMenus() {}

    protected static long layout(ModularContainer menu) {
        var panel = menu.getSyncManager()
            .getMainPSM();
        if (!(panel instanceof AccessorPortalMachinePanel view))
            throw new IllegalStateException("Missing the ModularUI panel layout");
        return MenuLayout.signature(menu, panel.getPanelName(), view.ipclassic$handlers(), view.ipclassic$actions());
    }

    /*
     * Remember the tile native widgets were built against before a replacement can occupy the same coordinates.
     */
    public static TileEntity capture(ModularSyncManager manager) {
        var menu = manager.getContainer();
        if (!(menu.getGuiData() instanceof PosGuiData data) || data instanceof Remote
            || data.getPlayer() != menu.getPlayer()) return null;
        var world = data.getWorld();
        if (world == null || world != menu.getPlayer().worldObj) return null;
        if (world instanceof WorldServer server) return new Cell(server, data.getX(), data.getY(), data.getZ()).tile();
        return world.blockExists(data.getX(), data.getY(), data.getZ()) ? data.getTileEntity() : null;
    }

    private static GuardedSync sync(ModularContainer menu, EntityPlayer player) {
        if (menu != player.openContainer || menu.isClientOnly()
            || menu.getPlayer() != player
            || menu.getGuiData() == null
            || menu.getGuiData()
                .getPlayer() != player)
            return null;
        var manager = menu.getSyncManager();
        if (!(manager instanceof GuardedSync guard) || !manager.isOpen()
            || manager.getContainer() != menu
            || manager.isClient() != player.worldObj.isRemote) return null;
        return guard;
    }

    private static boolean active(ModularContainer menu, EntityPlayer player) {
        var side = player.worldObj.isRemote ? ModularNetwork.CLIENT : ModularNetwork.SERVER.get(player);
        return side instanceof Network network && network.ipclassic$active(menu.getSyncManager());
    }

    protected static TileEntity nativeOwner(Container menu, EntityPlayerMP player) {
        if (!(menu instanceof ModularContainer modular) || !(modular.getGuiData() instanceof PosGuiData data)
            || data instanceof Remote) return null;
        var guard = sync(modular, player);
        if (guard == null || !active(modular, player)) return null;
        var owner = guard.ipclassic$owner();
        if (owner == null || owner.isInvalid()
            || owner.getWorldObj() != player.worldObj
            || data.getWorld() != player.worldObj
            || new Cell(player.getServerForPlayer(), data.getX(), data.getY(), data.getZ()).tile() != owner)
            return null;
        return data.getTileEntity() == owner ? owner : null;
    }

    public static boolean carry(ModularContainer menu, EntityPlayer player) {
        var guard = sync(menu, player);
        if (guard == null || !active(menu, player)) return false;
        guard.ipclassic$bind();
        return true;
    }

    /*
     * Only the open descriptor may see a projected server tile or the client tile retained during a world change.
     */
    public static TileEntity target(PosGuiData data) {
        if (data instanceof Remote remote) return remote.ipclassic$owner();
        var player = data.getPlayer();
        if (!(player.openContainer instanceof ModularContainer menu) || menu.getGuiData() != data) return null;
        if (player instanceof EntityPlayerMP server) {
            var target = PortalContainerSession.currentTarget();
            return target != null && target.player() == server
                && target.atBlock(data.getX(), data.getY(), data.getZ())
                && PortalContainerSession.projecting(server, menu) ? target.tile() : null;
        }
        var guard = sync(menu, player);
        return guard != null && guard.ipclassic$bound() ? guard.ipclassic$owner() : null;
    }

    public static boolean remote(Container menu) {
        return menu instanceof ModularContainer modular && modular.getGuiData() instanceof Remote;
    }

    public static boolean validate(Container menu, EntityPlayerMP player) {
        if (!(menu instanceof ModularContainer modular)) return true;
        var guard = sync(modular, player);
        if (guard == null) return false;
        if (modular.getGuiData() instanceof Remote remote) return remote.ipclassic$valid(player);
        guard.ipclassic$bind();
        return true;
    }

    /*
     * A closed manager can stay in ModularUI's reopen stack. Keep the binding until that manager is disposed.
     */
    public static boolean bound(Container menu) {
        if (!(menu instanceof ModularContainer modular) || modular.isClientOnly()) return false;
        return modular.getGuiData() instanceof Remote
            || modular.getSyncManager() instanceof GuardedSync guard && guard.ipclassic$bound();
    }

    public static boolean current(EntityPlayer player, ModularSyncManager manager) {
        var target = manager == null ? null : manager.getContainer();
        if (!bound(player.openContainer) && !bound(target)) return true;
        return target != null && target == player.openContainer
            && target.getSyncManager() == manager
            && manager.getPlayer() == player;
    }

    public static void widget(ModularSyncManager manager, Runnable action) {
        var menu = manager.getContainer();
        if (!bound(menu)) {
            action.run();
            return;
        }
        var player = manager.getPlayer();
        if (!manager.isOpen() || !current(player, manager)) return;
        if (menu.getGuiData() instanceof Remote remote && !remote.ipclassic$current(player)) return;
        if (player instanceof EntityPlayerMP server) PortalContainerSession.dispatch(server, menu, action);
        else if (player.worldObj.isRemote) PortalMenuView.invoke(player, menu, () -> {
            action.run();
            return null;
        });
    }
}
