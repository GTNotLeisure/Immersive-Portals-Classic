package dev.immersiveportals.classic.server;

import java.util.Map;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerChest;
import net.minecraft.inventory.ContainerHopper;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;

import com.google.common.collect.MapMaker;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.network.NetworkRegistry;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.net.EntityMenuMessage;
import dev.immersiveportals.classic.net.EntityMenuMessage.Open;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.net.SceneMessage.Actor;
import dev.immersiveportals.classic.server.PortalInteraction.Target;

public class PortalEntityMenus {

    private static final Map<Container, Slots> INVENTORIES = new MapMaker().weakKeys()
        .makeMap();

    public interface Binding {

        Entity ipclassic$menuOwner(EntityPlayerMP player);
    }

    private PortalEntityMenus() {}

    /*
     * A cart may put filters before its own storage. Keep indices so a weak key never retains the container.
     */
    private record Slots(int actor, int player, int size, int session) {

        private Entity owner(EntityPlayer user, Container menu) {
            if (menu.inventorySlots.size() != size || player >= 0 && menu.getSlot(player).inventory != user.inventory)
                return null;
            return menu.getSlot(actor).inventory instanceof Entity owner ? owner : null;
        }

        private static Slots find(EntityPlayer user, Container menu, int session) {
            Entity owner = null;
            int actor = -1, player = -1;
            int size = menu.inventorySlots.size();
            for (int i = 0; i < size; i++) {
                var slot = menu.getSlot(i);
                if (slot == null || slot.inventory instanceof TileEntity) return null;
                if (slot.inventory instanceof InventoryPlayer inventory) {
                    if (inventory != user.inventory) return null;
                    if (player < 0) player = i;
                } else if (slot.inventory instanceof Entity entity) {
                    if (owner != null && owner != entity) return null;
                    if (actor < 0) actor = i;
                    owner = entity;
                }
            }
            return owner == null ? null : new Slots(actor, player, size, session);
        }
    }

    public static boolean bound(EntityPlayer player, Container menu, Entity actor) {
        var slots = Slots.find(player, menu, 0);
        return slots != null && slots.owner(player, menu) == actor;
    }

    /*
     * The native handler decides how to encode an entity in x/y/z. The actual slot owner must be the clicked actor.
     */
    protected static void open(Target target, Object mod, int gui, int x, int y, int z) {
        var actor = target.hit().entityHit;
        if (actor instanceof EntityPlayer) return;
        int request = PortalInteraction.entityMenuRequest(target);
        if (request == 0) return;
        var provider = FMLCommonHandler.instance()
            .findContainerFor(mod);
        if (provider == null) return;
        var player = target.player();
        Container menu = null;
        boolean installed = false;
        try {
            menu = NetworkRegistry.INSTANCE.getRemoteGuiContainer(provider, player, gui, target.world(), x, y, z);
            if (menu == player.openContainer || menu == player.inventoryContainer) {
                menu = null;
                return;
            }
            if (menu == null || !bound(player, menu, actor)
                || !PortalContainerSession.canOpen(target, menu)
                || PortalInteraction.entityMenuRequest(target) != request) return;
            var pose = Actor.visible(actor);
            if (pose == null || !pose.matchesType(actor)) return;
            int session = PortalTileMenus.allocateSession();
            var slots = Slots.find(player, menu, session);
            if (slots == null || slots.owner(player, menu) != actor || slots.size() > Short.MAX_VALUE) return;
            player.getNextWindowId();
            int window = player.currentWindowId;
            menu.windowId = window;
            var open = new Open(
                provider.getModId(),
                gui,
                x,
                y,
                z,
                window,
                slots.size(),
                session,
                request,
                actor.getUniqueID(),
                pose);
            var message = new EntityMenuMessage(open, actor);
            if (!PortalTileMenus.pending(player, menu, window, slots.size())) return;
            player.closeContainer();
            if (!PortalTileMenus.pending(player, menu, window, slots.size())
                || PortalInteraction.entityMenuRequest(target) != request
                || !slots.equals(Slots.find(player, menu, session))
                || slots.owner(player, menu) != actor) return;
            INVENTORIES.put(menu, slots);
            player.openContainer = menu;
            installed = true;
            PortalNetwork.send(message, player);
            if (player.openContainer == menu && menu.windowId == window && INVENTORIES.get(menu) == slots)
                PortalContainerSession.initialize(target, menu);
        } catch (RuntimeException | LinkageError failure) {
            if (installed && player.openContainer == menu) player.closeScreen();
            ImmersivePortals.LOG.warn("Unable to open portal entity GUI {}:{}", provider.getModId(), gui, failure);
        } finally {
            if (!installed && menu != null && player.openContainer != menu) {
                try {
                    menu.onContainerClosed(player);
                } catch (RuntimeException | LinkageError failure) {
                    ImmersivePortals.LOG.warn("Unable to release a rejected entity GUI", failure);
                }
            }
        }
    }

    protected static void decline(EntityPlayerMP player, int window, int session) {
        var menu = player.openContainer;
        var slots = INVENTORIES.get(menu);
        if (slots != null && session != 0
            && slots.session() == session
            && menu.windowId == window
            && PortalContainerSession.tracked(menu, player)) player.closeContainer();
    }

    protected static void closed(Container menu) {
        INVENTORIES.remove(menu);
    }

    protected static boolean isolated(Container menu) {
        var slots = INVENTORIES.get(menu);
        return slots != null && slots.session() != 0;
    }

    protected static Entity owner(EntityPlayerMP player, Container menu) {
        if (menu instanceof Binding binding) return binding.ipclassic$menuOwner(player);
        if (menu.getClass() == ContainerChest.class)
            return ((ContainerChest) menu).getLowerChestInventory() instanceof Entity actor ? actor : null;
        if (menu.getClass() == ContainerHopper.class)
            return menu.getSlot(0).inventory instanceof Entity actor ? actor : null;
        var slots = INVENTORIES.get(menu);
        if (slots == null) {
            slots = Slots.find(player, menu, 0);
            if (slots == null) return null;
            INVENTORIES.put(menu, slots);
        }
        return slots.owner(player, menu);
    }

    protected static boolean validAction(EntityPlayerMP player, Container menu, Entity actor) {
        var slots = INVENTORIES.get(menu);
        return slots == null
            || slots.owner(player, menu) == actor && slots.equals(Slots.find(player, menu, slots.session()));
    }

    protected static boolean validOwner(EntityPlayerMP player, Container menu, Entity actor) {
        if (menu instanceof Binding binding) return binding.ipclassic$menuOwner(player) == actor;
        var slots = INVENTORIES.get(menu);
        return slots == null || slots.owner(player, menu) == actor;
    }

    protected static boolean current(EntityPlayerMP player, WorldServer world, Entity actor) {
        return world != null && actor != null
            && actor.isEntityAlive()
            && actor.worldObj == world
            && actor.dimension == world.provider.dimensionId
            && world.getEntityByID(actor.getEntityId()) == actor
            && owner(player, player.openContainer) == actor;
    }

    protected static Vec3D center(Entity actor) {
        var box = actor.boundingBox;
        return new Vec3D((box.minX + box.maxX) * 0.5, (box.minY + box.maxY) * 0.5, (box.minZ + box.maxZ) * 0.5);
    }
}
