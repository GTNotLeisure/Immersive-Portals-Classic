package dev.immersiveportals.classic.server;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.network.play.server.S2EPacketCloseWindow;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraftforge.common.util.FakePlayer;

import com.google.common.collect.MapMaker;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.network.internal.FMLNetworkHandler;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.BlockMenu;
import dev.immersiveportals.classic.compat.FmlMenu;
import dev.immersiveportals.classic.compat.LinkedInventoryMenu;
import dev.immersiveportals.classic.compat.MachineMenus;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.net.MenuWidgetMessage;
import dev.immersiveportals.classic.net.ModMenuMessage;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.net.TileMenuAction;
import dev.immersiveportals.classic.net.TileMenuMessage;
import dev.immersiveportals.classic.portal.MenuTile;
import dev.immersiveportals.classic.portal.TileMenuAdapter;
import dev.immersiveportals.classic.portal.TileMenuAdapter.NativeWidgets;
import dev.immersiveportals.classic.portal.TileMenuAdapter.Widgets;
import dev.immersiveportals.classic.server.PortalInteraction.Target;
import dev.immersiveportals.classic.server.PortalMenuTravel.Anchor;
import io.netty.buffer.ByteBuf;

public class PortalTileMenus {

    private static final List<TileMenuAdapter> ADAPTERS = new ArrayList<>();
    private static final Map<Container, PortalTileMenus> ACTIVE = new MapMaker().weakKeys()
        .makeMap();
    private static final ThreadLocal<Opening> OPENING = new ThreadLocal<>();
    private static final ThreadLocal<Boolean> INSTALLING = new ThreadLocal<>();
    private static int nextSession;

    private record Opening(Target target, TileMenuAdapter adapter, MenuTile address, TileEntity tile, int orientation,
        int previousWindow, int previousSession, Anchor anchor) {

        private Opening(Target target, TileMenuAdapter adapter, MenuTile address, TileEntity tile) {
            this(target, adapter, address, tile, adapter.orientation(tile), 0, 0, null);
        }

        private boolean replacing() {
            return previousWindow != 0;
        }

        private boolean current() {
            return anchor == null ? target.currentBlock(false) : target.menuCurrent();
        }
    }

    private final MenuTile address;
    private final TileMenuAdapter adapter;
    private final int side;
    private final int orientation;
    private final int session = allocateSession();
    private final Thread thread = Thread.currentThread();
    private final WeakReference<TileEntity> owner;
    private byte[] state;
    private byte[] pending;

    private PortalTileMenus(Opening opening) {
        address = opening.address();
        adapter = opening.adapter();
        side = opening.target()
            .hit().sideHit;
        orientation = opening.orientation();
        owner = new WeakReference<>(opening.tile());
        state = adapter.describe(opening.tile());
    }

    public static void register(TileMenuAdapter adapter) {
        ADAPTERS.add(adapter);
    }

    protected static int allocateSession() {
        if (++nextSession == 0) ++nextSession;
        return nextSession;
    }

    public static TileMenuAdapter adapter(Block block) {
        for (var adapter : ADAPTERS) {
            if (adapter.handles(block)) return adapter;
        }
        return null;
    }

    /*
     * A native menu with temporary slots can still identify its device through the registered adapter.
     */
    protected static TileEntity nativeOwner(Container menu, EntityPlayerMP player) {
        for (var adapter : ADAPTERS) {
            var tile = adapter.owner(menu, player);
            if (tile != null && tile.getWorldObj() == player.worldObj
                && !tile.isInvalid()
                && adapter.accepts(tile.getBlockType(), tile)) return tile;
        }
        return null;
    }

    public static TileMenuAdapter opening() {
        var request = OPENING.get();
        return request == null ? null : request.adapter();
    }

    protected static Anchor reopening(Target target) {
        var opening = OPENING.get();
        return opening != null && opening.target() == target ? opening.anchor() : null;
    }

    public static boolean attached(EntityPlayerMP player, double x, double y, double z) {
        var opening = OPENING.get();
        if (opening != null) return opening.target()
            .player() == player && attached(opening.address(), opening.adapter(), x, y, z);
        var active = ACTIVE.get(player.openContainer);
        return active != null && attached(active.address, active.adapter, x, y, z);
    }

    private static boolean attached(MenuTile address, TileMenuAdapter adapter, double x, double y, double z) {
        return address.at(x, y, z) || adapter instanceof LinkedInventoryMenu menu && menu.attached(x, y, z);
    }

    protected static boolean installing(EntityPlayerMP player) {
        if (INSTALLING.get() == null) return false;
        var opening = OPENING.get();
        var target = opening == null ? PortalInteraction.currentTarget() : opening.target();
        return target != null && target.player() == player;
    }

    public static boolean activate(Target target, TileMenuAdapter adapter, BooleanSupplier nativeClick) {
        var player = target.player();
        if (OPENING.get() != null || player instanceof FakePlayer || !PortalInteraction.menuInput(player)) return false;
        var hit = target.hit();
        var address = target.menuTile();
        var tile = target.tile();
        if (address == null || !adapter.accepts(address.block(), tile)
            || !adapter.usable(player, tile)
            || !adapter.allowed(player, tile, hit.sideHit)) return false;
        OPENING.set(new Opening(target, adapter, address, tile));
        try {
            return nativeClick.getAsBoolean();
        } finally {
            OPENING.remove();
        }
    }

    /*
     * Both FML open paths lack a dimension. Each new window needs its own validated request.
     */
    public static boolean intercept(EntityPlayerMP player, Object mod, int gui, World world, int x, int y, int z) {
        var click = PortalInteraction.currentTarget();
        if (PortalInteraction.remote(player) || click != null && click.player() == player
            && (click.hit().entityHit != null || FmlMenu.needsLayout(mod, gui, click.tile())
                || click.tile() == null && click.block() != null && BlockMenu.handles(mod, click.block()))) {
            open(player, mod, gui, world, x, y, z);
            return true;
        }
        var target = PortalContainerSession.actionTarget(player);
        if (!PortalContainerSession.remoteCallback(player)) {
            return target != null && PortalContainerSession.nativePage(
                player,
                world,
                x,
                FmlMenu.blockY(mod, gui, target.tile(), y),
                z,
                () -> FMLNetworkHandler.openGui(player, mod, gui, world, x, y, z));
        }
        if (target == null || OPENING.get() != null || world != target.world() && world != player.worldObj) return true;
        var menu = player.openContainer;
        var current = ACTIVE.get(menu);
        if (current != null && current.adapter instanceof FmlMenu
            && current.owner.get() == target.tile()
            && current.adapter.mod() == FMLCommonHandler.instance()
                .findContainerFor(mod)
            && target.atBlock(x, FmlMenu.blockY(mod, gui, target.tile(), y), z)) {
            PortalContainerSession.changePage(player, () -> current.replace(target, menu, gui, y));
        }
        return true;
    }

    /*
     * Finish the old click and its transaction before retiring the window that received it.
     */
    private void replace(Target target, Container menu, int gui, int guiY) {
        var player = target.player();
        if (ACTIVE.get(menu) != this || !PortalContainerSession.tracked(menu, player)
            || player.inventory.getItemStack() != null
            || !menu.isPlayerNotUsingContainer(player)) return;
        var tile = target.tile();
        var next = FmlMenu.create(adapter.mod(), gui, tile, guiY);
        var nextAddress = target.menuTile();
        if (next == null || nextAddress == null
            || !target.menuCurrent()
            || ACTIVE.get(menu) != this
            || !PortalContainerSession.tracked(menu, player)) return;
        int window = menu.windowId;
        var opening = new Opening(
            target,
            next,
            nextAddress,
            tile,
            next.orientation(tile),
            window,
            session,
            PortalContainerSession.anchor(target));
        player.closeContainer();
        if (player.openContainer != player.inventoryContainer) return;
        OPENING.set(opening);
        try {
            PortalContainerSession.activate(target, () -> {
                install(opening, gui);
                return true;
            });
        } finally {
            OPENING.remove();
            if (player.openContainer == player.inventoryContainer)
                player.playerNetServerHandler.sendPacket(new S2EPacketCloseWindow(window));
        }
    }

    public static void open(EntityPlayerMP player, Object mod, int gui, World world, int x, int y, int z) {
        var target = PortalContainerSession.currentTarget();
        if (target == null || INSTALLING.get() != null
            || player instanceof FakePlayer
            || !PortalInteraction.menuInput(player)
            || target.player() != player
            || world != target.world() && world != player.worldObj
            || player.openContainer != player.inventoryContainer) return;
        if (target.hit().entityHit != null) {
            if (PortalInteraction.containerWorld(player, world) != target.world()) return;
            INSTALLING.set(true);
            try {
                PortalEntityMenus.open(target, mod, gui, x, y, z);
            } finally {
                INSTALLING.remove();
            }
            return;
        }
        int blockY = target.tile() == null ? y : FmlMenu.blockY(mod, gui, target.tile(), y);
        if (!target.routeOpen() || !Protection.allowUse(player, target.world(), x, blockY, z)
            || !Protection.allowEdit(player, target.world(), x, blockY, z)
            || !Protection.allowItem(player, target.world(), x, z)) return;
        var opening = OPENING.get();
        if (opening == null) {
            openUniversal(target, mod, gui, x, blockY, z, y);
        } else if (target.atBlock(x, blockY, z) && opening.target() == target
            && opening.adapter()
                .mod()
                .getMod() == mod
            && opening.adapter()
                .guiId(opening.address(), target.hit().sideHit) == gui
            && gui >= 0) {
                install(opening, gui);
            }
    }

    private static void openUniversal(Target target, Object mod, int gui, int x, int y, int z, int guiY) {
        var provider = FMLCommonHandler.instance()
            .findContainerFor(mod);
        if (provider == null || MachineMenus.supported(target.block())) return;
        var address = target.menuTile();
        if (address == null) return;
        var tile = target.tile();
        FmlMenu adapter;
        if (target.atBlock(x, y, z)) {
            adapter = tile == null ? BlockMenu.forBlock(provider, gui, address)
                : FmlMenu.create(provider, gui, tile, guiY);
        } else {
            if (tile == null) return;
            tile = new Cell(target.world(), x, y, z).tile();
            adapter = FmlMenu.controller(provider, gui, target.tile(), tile);
            if (adapter == null) return;
            address = MenuTile.at(target.world(), x, y, z);
        }
        if (adapter == null) return;
        var opening = new Opening(target, adapter, address, tile);
        OPENING.set(opening);
        try {
            install(opening, gui);
        } finally {
            OPENING.remove();
        }
    }

    private static boolean linked(Target target, MenuTile address, TileMenuAdapter adapter, TileEntity owner) {
        var part = target.tile();
        if (part == owner) {
            if (!target.atBlock(address.x(), address.y(), address.z())) return false;
        } else {
            var hit = target.hit();
            if (part == null || owner == null
                || !PortalInteraction.canAccess(target)
                || !Protection.allowEdit(target.player(), target.world(), hit.blockX, hit.blockY, hit.blockZ)
                || !Protection.allowItem(target.player(), target.world(), hit.blockX, hit.blockZ)) return false;
        }
        return adapter.linked(part, owner);
    }

    private static boolean allowed(Opening opening, Container prepared) {
        var target = opening.target();
        var player = target.player();
        var address = opening.address();
        var adapter = opening.adapter();
        var world = target.world();
        var tile = opening.tile();
        return address.matches(world, tile) && linked(target, address, adapter, tile)
            && (prepared == null || adapter.boundTo(prepared, player, tile))
            && PortalContainerSession.currentTarget() == target
            && player.openContainer == player.inventoryContainer
            && (opening.replacing() ? player.inventory.getItemStack() == null : PortalInteraction.menuInput(player))
            && adapter.accepts(address.block(), tile)
            && adapter.orientation(tile) == opening.orientation()
            && adapter.usable(player, tile)
            && adapter.allowed(player, tile, target.hit().sideHit)
            && Protection.allowEdit(player, world, address.x(), address.y(), address.z())
            && Protection.allowUse(player, world, address.x(), address.y(), address.z())
            && Protection.allowItem(player, world, address.x(), address.z())
            && opening.current();
    }

    protected static boolean pending(EntityPlayerMP player, Container menu, int window, int slots) {
        return player.openContainer == player.inventoryContainer && player.currentWindowId == window
            && menu.windowId == window
            && menu.inventorySlots.size() == slots;
    }

    private static void install(Opening opening, int gui) {
        var target = opening.target();
        var player = target.player();
        var adapter = opening.adapter();
        var address = opening.address();
        var world = target.world();
        Container menu = null;
        boolean installed = false;
        INSTALLING.set(true);
        try {
            if (!allowed(opening, null)) return;
            menu = NetworkRegistry.INSTANCE.getRemoteGuiContainer(
                adapter.mod(),
                player,
                gui,
                world,
                address.x(),
                adapter.guiY(address.y()),
                address.z());
            if (menu == player.openContainer || menu == player.inventoryContainer) {
                menu = null;
                return;
            }
            if (menu == null && adapter instanceof FmlMenu nativeMenu) menu = nativeMenu.clientOnlyContainer();
            if (menu == null || !adapter.boundTo(menu, player, opening.tile())
                || !PortalContainerSession.canOpen(target, menu)
                || !allowed(opening, null)) return;
            var remote = new PortalTileMenus(opening);
            player.getNextWindowId();
            int window = player.currentWindowId;
            int slots = menu.inventorySlots.size();
            menu.windowId = window;
            IMessage message = adapter instanceof FmlMenu nativeMenu ? new ModMenuMessage(
                adapter.mod()
                    .getModId(),
                gui,
                address,
                menu,
                remote.session,
                remote.state,
                nativeMenu.sendDescription() ? opening.tile() : null,
                opening.previousWindow(),
                opening.previousSession(),
                opening.tile() == target.tile() ? address : target.menuTile())
                : new TileMenuMessage(address, menu.windowId, remote.session, remote.state);
            if (!pending(player, menu, window, slots) || !opening.current()) return;
            if (!opening.replacing()) player.closeContainer();
            /*
             * Native inventory closure and description callbacks can change the window, its slots or the target.
             */
            if (!pending(player, menu, window, slots) || !allowed(opening, menu)
                || !pending(player, menu, window, slots)) return;
            ACTIVE.put(menu, remote);
            player.openContainer = menu;
            installed = true;
            PortalNetwork.send(message, player);
            if (player.openContainer != menu || menu.windowId != window) {
                ACTIVE.remove(menu, remote);
                return;
            }
            if (ACTIVE.get(menu) != remote) return;
            PortalContainerSession.initialize(target, menu);
            if (opening.replacing() && ACTIVE.get(menu) == remote && player.openContainer == menu)
                PortalContainerSession.track(target, opening.anchor());
        } catch (RuntimeException | LinkageError failure) {
            if (installed && player.openContainer == menu) player.closeScreen();
            ImmersivePortals.LOG.warn(
                "Unable to open portal GUI {}:{}",
                adapter.mod()
                    .getModId(),
                gui,
                failure);
        } finally {
            try {
                if (!installed && menu != null && player.openContainer != menu) menu.onContainerClosed(player);
            } catch (RuntimeException | LinkageError failure) {
                ImmersivePortals.LOG.warn("Unable to release a rejected portal GUI", failure);
            } finally {
                INSTALLING.remove();
            }
        }
    }

    public static boolean validate(Container menu, EntityPlayerMP player) {
        var remote = ACTIVE.get(menu);
        if (remote == null) {
            if (!(menu instanceof NativeWidgets widgets) || widgets.ipclassic$widgetSession() == 0) return true;
            var target = PortalContainerSession.currentTarget();
            var tile = widgets.ipclassic$widgetOwner();
            return tile != null && target != null
                && target.player() == player
                && target.tile() == tile
                && Protection.allowUse(player, target.world(), tile.xCoord, tile.yCoord, tile.zCoord)
                && Protection.allowEdit(player, target.world(), tile.xCoord, tile.yCoord, tile.zCoord)
                && Protection.allowItem(player, target.world(), tile.xCoord, tile.zCoord)
                && (!(tile instanceof net.minecraft.inventory.IInventory inv) || inv.isUseableByPlayer(player));
        }
        if (player.openContainer != menu || remote.thread != Thread.currentThread()) return false;
        var tile = remote.owner.get();
        var address = remote.address;
        var target = PortalContainerSession.currentTarget();
        if (target == null || target.player() != player || !remote.adapter.boundTo(menu, player, tile)) return false;
        var world = target.world();
        if (!linked(target, address, remote.adapter, tile) || target.hit().sideHit != remote.side
            || !address.matches(world, tile, remote.adapter.mutableMetadata(address.block()))
            || !remote.adapter.accepts(address.block(), tile)
            || remote.adapter.orientation(tile) != remote.orientation
            || !remote.adapter.usable(player, tile)
            || !remote.adapter.allowed(player, tile, remote.side)
            || !Protection.allowUse(player, world, address.x(), address.y(), address.z())
            || !Protection.allowEdit(player, world, address.x(), address.y(), address.z())
            || !Protection.allowItem(player, world, address.x(), address.z())) return false;
        var next = remote.adapter.describe(tile);
        remote.pending = Arrays.equals(remote.state, next) ? null : next;
        return true;
    }

    /*
     * Adapter callbacks can remove a portal or replace the current window. Publish only after the final route check.
     */
    public static void publish(Container menu, EntityPlayerMP player) {
        var remote = ACTIVE.get(menu);
        if (remote == null || remote.thread != Thread.currentThread()
            || player.openContainer != menu
            || remote.pending == null) return;
        var next = remote.pending;
        remote.pending = null;
        if (next.length != 0)
            PortalNetwork.send(new TileMenuMessage(null, menu.windowId, remote.session, next), player);
        remote.state = next;
    }

    public static void configure(EntityPlayerMP player, int window, int session, int key, int value) {
        configure(player, window, session, key, value, "");
    }

    public static void configure(EntityPlayerMP player, int window, int session, int key, int value, String text) {
        configure(player, window, session, key, value, text, null);
    }

    public static void configure(EntityPlayerMP player, int window, int session, int key, int value, String text,
        byte[] payload) {
        var menu = player.openContainer;
        var remote = ACTIVE.get(menu);
        if (remote == null && key == TileMenuAction.DECLINE && value == 0 && text.isEmpty() && payload == null) {
            PortalEntityMenus.decline(player, window, session);
            return;
        }
        if (remote == null || menu.windowId != window
            || remote.session != session
            || remote.thread != Thread.currentThread()) return;
        if (key == TileMenuAction.DECLINE) {
            if (value == 0 && text.isEmpty()) player.closeContainer();
            return;
        }
        PortalContainerSession.dispatch(
            player,
            menu,
            () -> { if (ACTIVE.get(menu) == remote) remote.configure(player, menu, key, value, text, payload); });
    }

    private void configure(EntityPlayerMP player, Container menu, int key, int value, String text, byte[] payload) {
        try {
            var tile = owner.get();
            if (tile == null || !address.matches(tile.getWorldObj(), tile, adapter.mutableMetadata(address.block()))
                || player.openContainer != menu
                || ACTIVE.get(menu) != this) return;
            boolean changed = key == TileMenuAction.PAYLOAD
                ? value == 0 && text.isEmpty()
                    && payload != null
                    && payload.length > 0
                    && payload.length <= TileMenuAction.MAX_PAYLOAD
                    && adapter.handlePacket(player, tile, payload)
                : payload == null && adapter.configure(player, tile, key, value, text);
            if (changed && !tile.isInvalid() && player.openContainer == menu && ACTIVE.get(menu) == this) {
                tile.markDirty();
                state = null;
            }
        } catch (RuntimeException | LinkageError failure) {
            if (player.openContainer == menu) player.closeScreen();
            ImmersivePortals.LOG.warn("Unable to apply a portal menu action", failure);
        }
    }

    protected static int carryWidgets(Container menu) {
        if (!(menu instanceof NativeWidgets widgets) || ACTIVE.containsKey(menu)) return 0;
        if (widgets.ipclassic$widgetSession() == 0) widgets.ipclassic$bindWidgets(allocateSession());
        return widgets.ipclassic$widgetSession();
    }

    private static int widgetSession(Container menu, PortalTileMenus remote) {
        if (remote != null) return remote.adapter instanceof Widgets ? remote.session : 0;
        return menu instanceof NativeWidgets widgets ? widgets.ipclassic$widgetSession() : 0;
    }

    public static void sendWidget(EntityPlayerMP player, Container menu, int widget, ByteBuf payload) {
        if (!PortalContainerSession.tracked(menu, player)) return;
        int session = widgetSession(menu, ACTIVE.get(menu));
        if (session == 0) return;
        if (!MenuWidgetMessage.accepts(payload)) {
            PortalNetwork.enqueue(player, () -> {
                if (PortalContainerSession.tracked(menu, player) && widgetSession(menu, ACTIVE.get(menu)) == session)
                    player.closeScreen();
            });
            return;
        }
        PortalNetwork.send(new MenuWidgetMessage.ToClient(menu.windowId, session, widget, payload), player);
    }

    public static void widget(EntityPlayerMP player, int window, int session, int widget, byte[] payload) {
        var menu = player.openContainer;
        var remote = ACTIVE.get(menu);
        if (menu.windowId != window || session == 0
            || remote != null && remote.thread != Thread.currentThread()
            || widgetSession(menu, remote) != session
            || !((remote == null ? menu : remote.adapter) instanceof Widgets receiver)) return;
        PortalContainerSession.dispatch(player, menu, () -> {
            if (menu.windowId != window || ACTIVE.get(menu) != remote) return;
            try {
                receiver.handleWidget(player, menu, widget, payload);
            } catch (RuntimeException | LinkageError failure) {
                if (player.openContainer == menu) player.closeScreen();
                ImmersivePortals.LOG.warn("Unable to apply a portal widget action", failure);
            }
        });
    }

    public static boolean validatePacket(EntityPlayerMP player) {
        var menu = player.openContainer;
        var remote = ACTIVE.get(menu);
        return remote != null && remote.thread == Thread.currentThread()
            && PortalContainerSession.tracked(menu)
            && PortalContainerSession.validateClick(player)
            && player.openContainer == menu;
    }

    public static boolean active(Container menu) {
        return ACTIVE.containsKey(menu);
    }

    public static boolean active(Container menu, Class<? extends TileMenuAdapter> type) {
        var remote = ACTIVE.get(menu);
        return remote != null && type.isInstance(remote.adapter);
    }

    public static void closed(Container menu) {
        ACTIVE.remove(menu);
        PortalEntityMenus.closed(menu);
    }
}
