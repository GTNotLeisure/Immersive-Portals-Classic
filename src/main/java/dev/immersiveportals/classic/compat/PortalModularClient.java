package dev.immersiveportals.classic.compat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.network.PacketBuffer;

import com.cleanroommc.modularui.network.ModularNetwork;
import com.cleanroommc.modularui.network.NetworkHandler;
import com.cleanroommc.modularui.network.packets.CloseGuiPacket;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.PortalTargeting;
import dev.immersiveportals.classic.client.PortalTileView;
import dev.immersiveportals.classic.compat.ModularMenus.Network;
import dev.immersiveportals.classic.compat.ModularMenus.Remote;
import dev.immersiveportals.classic.portal.MenuTile;
import dev.immersiveportals.classic.portal.PortalMenuView;

@SideOnly(Side.CLIENT)
public class PortalModularClient {

    private PortalModularClient() {}

    public static void openClient(NetHandlerPlayClient handler, int window, int id, PacketBuffer buffer,
        Runnable open) {
        var client = Minecraft.getMinecraft();
        var player = client.thePlayer;
        if (player == null || handler != client.getNetHandler() || id < 0 || id > 100_000) return;
        var network = (Network) (Object) ModularNetwork.CLIENT;
        if (network.ipclassic$manager(id) != null) return;
        boolean accepted = false;
        try {
            if (window < 1 || window > 100
                || player.openContainer != player.inventoryContainer
                || client.currentScreen instanceof GuiContainer
                || !player.worldObj.isRemote) return;
            var address = MenuTile.read(new PacketBuffer(buffer.duplicate()));
            var source = player.worldObj;
            int slot = player.inventory.currentItem;
            var held = player.getHeldItem();
            var context = PortalTileView.construct(player, address, open);
            if (context == null) return;
            var manager = network.ipclassic$manager(id);
            if (manager == null || !manager.isOpen()
                || manager.getContainer() != player.openContainer
                || !ModularMenus.current(player, manager)
                || player != client.thePlayer
                || handler != client.getNetHandler()
                || player.worldObj != source
                || player.inventory.currentItem != slot
                || player.getHeldItem() != held
                || player.inventory.getItemStack() != null
                || !(client.currentScreen instanceof GuiContainer screen)
                || screen.inventorySlots != player.openContainer
                || player.openContainer.windowId != window
                || !(manager.getContainer()
                    .getGuiData() instanceof Remote data)
                || data.ipclassic$owner() != context.tile()
                || !data.ipclassic$valid(player)
                || !PortalTargeting.current(context.ray())) return;
            PortalMenuView.bind(player, player.openContainer, context.tile(), context.ray(), context);
            accepted = true;
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn("Unable to open a remote ModularUI window", failure);
        } finally {
            if (!accepted && handler == client.getNetHandler() && player == client.thePlayer) {
                try {
                    discard(client, network, id, window);
                } catch (RuntimeException | LinkageError failure) {
                    ImmersivePortals.LOG.warn("Unable to release a rejected ModularUI window", failure);
                } finally {
                    NetworkHandler.sendToServer(new CloseGuiPacket(id, true));
                }
            }
        }
    }

    private static void discard(Minecraft client, Network network, int id, int window) {
        var manager = network.ipclassic$manager(id);
        if (manager == null || manager.getPlayer() != client.thePlayer) return;
        var menu = manager.getContainer();
        if (!ModularMenus.remote(menu) || menu.windowId != window) return;
        var player = client.thePlayer;
        try {
            network.ipclassic$discard(id, manager);
        } finally {
            if (player.openContainer == menu) player.openContainer = player.inventoryContainer;
            PortalMenuView.unbind(menu);
            if (client.currentScreen instanceof GuiContainer screen && screen.inventorySlots == menu)
                client.displayGuiScreen(null);
        }
    }
}
