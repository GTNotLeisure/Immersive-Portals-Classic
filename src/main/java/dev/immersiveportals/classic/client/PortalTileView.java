package dev.immersiveportals.classic.client;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.item.ItemStack;
import net.minecraft.network.INetHandler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.World;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalContext;
import dev.immersiveportals.classic.api.client.PortalTargets;
import dev.immersiveportals.classic.compat.BlockMenu;
import dev.immersiveportals.classic.compat.ConduitMenu;
import dev.immersiveportals.classic.compat.FmlMenu;
import dev.immersiveportals.classic.compat.MachineMenus;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.net.EntityMenuMessage.Open;
import dev.immersiveportals.classic.net.MenuWidgetMessage;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.net.SceneAppearance;
import dev.immersiveportals.classic.net.TileDescriptions.Entry;
import dev.immersiveportals.classic.net.TileMenuAction;
import dev.immersiveportals.classic.net.UseMessage.Aim;
import dev.immersiveportals.classic.portal.MenuTile;
import dev.immersiveportals.classic.portal.PortalMenuView;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.portal.TileMenuAdapter;
import dev.immersiveportals.classic.portal.TileMenuAdapter.NativeWidgets;
import dev.immersiveportals.classic.server.PortalEntityMenus;
import dev.immersiveportals.classic.server.PortalTileMenus;
import io.netty.buffer.ByteBuf;

@SideOnly(Side.CLIENT)
public class PortalTileView {

    private static Request pending;
    private static PortalTileView current;
    private static Opened last;
    private static MenuWorld building;
    private static Setup initializing;

    private record Initial(Container menu, MenuWidgetMessage.ToServer message) {}

    private record Opened(WeakReference<INetHandler> connection, int window, int session) {}

    private record Page(String mod, int gui, int slots, Entry description, int previousWindow, int previousSession,
        MenuTile selection) {}

    private record Setup(int window, int session, TileMenuAdapter adapter, List<Initial> updates) {

        private boolean flush(Container menu) {
            for (var update : updates) {
                if (update.menu() == menu && update.message() == null) return false;
            }
            for (var update : updates) {
                if (update.menu() == menu) PortalNetwork.sendToServer(update.message());
            }
            return true;
        }
    }

    private record Request(PortalContext context, int tick, Aim aim, ItemStack held, boolean local) {

        private static Request capture(EntityPlayer player, PortalContext context, Aim aim) {
            return new Request(
                context,
                player.ticksExisted,
                aim,
                ItemStack.copyItemStack(player.getHeldItem()),
                PortalMenuView.local(player, player.openContainer));
        }

        private boolean active(EntityPlayer player) {
            return player != null && context.player() == player
                && context.source() == player.worldObj
                && player.inventory.currentItem == aim.slot()
                && acceptsHand(player, context, aim)
                && ItemStack.areItemStacksEqual(player.getHeldItem(), held)
                && player.inventory.getItemStack() == null
                && player.ticksExisted - tick >= 0
                && player.ticksExisted - tick <= 80;
        }

        private boolean matches(EntityPlayer player, MenuTile address) {
            return active(player) && (local || PortalTargeting.current(context.ray()))
                && context.ray()
                    .dimension() == address.dimension()
                && aim.x() == address.x()
                && aim.y() == address.y()
                && aim.z() == address.z();
        }

        private PortalContext menu(MenuWorld world) {
            /*
             * The player may have turned before the menu descriptor arrived.
             */
            return new PortalContext(
                context.player(),
                context.source(),
                world,
                context.ray(),
                context.hit(),
                world.tile(),
                context.eye(),
                context.look(),
                context.transform());
        }
    }

    private final WeakReference<Container> menu;
    private final WeakReference<GuiScreen> display;
    private final TileMenuAdapter adapter;
    private final int window;
    private final int session;

    private PortalTileView(Container menu, TileMenuAdapter adapter, int window, int session, GuiScreen display) {
        this.menu = new WeakReference<>(menu);
        this.display = display == null ? null : new WeakReference<>(display);
        this.adapter = adapter;
        this.window = window;
        this.session = session;
    }

    public static void request(EntityPlayer player, PortalRay ray, Aim aim) {
        request(player, ray, aim, PortalTargets.target(false));
    }

    private static boolean acceptsHand(EntityPlayer player, PortalContext context, Aim aim) {
        return !player.isSneaking() || player.getHeldItem() == null
            || Mods.enderMenus() && ConduitMenu.tool(
                player,
                context.world()
                    .getBlock(aim.x(), aim.y(), aim.z()));
    }

    public static void request(EntityPlayer player, PortalRay ray, Aim aim, PortalContext context) {
        if (context == null || context.player() != player
            || context.ray() != ray
            || aim.y() < 0
            || !context.atBlock(aim.x(), aim.y(), aim.z())
            || context.hit().sideHit != aim.side()
            || !acceptsHand(player, context, aim)
            || player.inventory.getItemStack() != null) {
            pending = null;
            return;
        }
        pending = Request.capture(player, context, aim);
    }

    private static Request take(EntityPlayer player, MenuTile address) {
        var request = pending;
        if (request == null || !request.matches(player, address)) return null;
        pending = null;
        return Minecraft.getMinecraft().currentScreen == null ? request : null;
    }

    public static PortalRay consume(EntityPlayer player, MenuTile address) {
        var request = take(player, address);
        return request == null ? null
            : request.context()
                .ray();
    }

    public static PortalContext construct(EntityPlayer player, MenuTile address, Runnable open) {
        if (building != null) return null;
        var request = take(player, address);
        if (request == null) return null;
        building = new MenuWorld(address);
        try {
            var context = request.menu(building);
            return PortalTargets.invoke(context, () -> {
                open.run();
                return request.matches(player, address) && address.matches(context.world(), context.tile()) ? context
                    : null;
            });
        } finally {
            building = null;
        }
    }

    public static void clear() {
        pending = null;
        current = null;
        building = null;
        initializing = null;
    }

    public static void receive(MessageContext context, MenuTile address, int window, int session, byte[] state) {
        receiveMod(context, address, window, session, state, null, -1, 0, null);
    }

    /*
     * Window IDs repeat after 100 opens. Compare the server's sequence before consuming a new click.
     */
    private static boolean fresh(MessageContext context, int window, int session) {
        if (last != null && last.connection()
            .get() == context.netHandler && session - last.session() <= 0) return false;
        last = new Opened(new WeakReference<>(context.netHandler), window, session);
        return true;
    }

    public static void receiveEntity(MessageContext context, Open open, SceneAppearance appearance) {
        ClientPortals.enqueue(context, () -> {
            if (!fresh(context, open.window(), open.session())) return;
            boolean opened = false;
            try {
                var ray = PortalUseFeedback.takeEntity(open.request(), open.actor());
                if (ray == null) return;
                var player = Minecraft.getMinecraft().thePlayer;
                var world = new EntityMenuWorld(open, appearance);
                var actor = world.getEntityByID(
                    open.actor()
                        .id());
                var view = PortalContext.project(
                    player,
                    world,
                    ray,
                    new MovingObjectPosition(actor),
                    null,
                    PortalRay.eye(player),
                    PortalRay.point(player.getLookVec()));
                opened = PortalTargets.invoke(view, () -> openEntity(open, world, view));
            } catch (RuntimeException | LinkageError failure) {
                ImmersivePortals.LOG.warn("Unable to open portal entity GUI {}:{}", open.mod(), open.gui(), failure);
            } finally {
                if (!opened) decline(open.window(), open.session());
            }
        });
    }

    private static boolean openEntity(Open open, EntityMenuWorld world, PortalContext view) {
        var provider = Loader.instance()
            .getIndexedModList()
            .get(open.mod());
        if (provider == null) return false;
        var player = view.player();
        var screen = NetworkRegistry.INSTANCE
            .getLocalGuiContainer(provider, player, open.gui(), world, open.x(), open.y(), open.z());
        if (!(screen instanceof GuiContainer gui)) return false;
        var menu = gui.inventorySlots;
        if (menu == null || menu == player.inventoryContainer || menu == player.openContainer) return false;
        var client = Minecraft.getMinecraft();
        var actor = world.getEntityByID(
            open.actor()
                .id());
        if (client.thePlayer != player || client.theWorld != view.source()
            || client.currentScreen != null
            || player.openContainer != player.inventoryContainer
            || !PortalTargeting.current(view.ray())
            || !world.matches(open)
            || menu.inventorySlots.size() != open.slots()
            || !PortalEntityMenus.bound(player, menu, actor)) {
            menu.onContainerClosed(player);
            return false;
        }
        menu.windowId = open.window();
        var binding = new PortalTileView(menu, null, open.window(), open.session(), null);
        current = binding;
        PortalMenuView.bind(player, menu, null, view.ray(), view);
        FMLCommonHandler.instance()
            .showGuiScreen(gui);
        return current == binding && client.currentScreen == gui
            && player.openContainer == menu
            && menu.windowId == open.window()
            && menu.inventorySlots.size() == open.slots()
            && PortalMenuView.bound(player, menu)
            && world.matches(open)
            && PortalEntityMenus.bound(player, menu, actor);
    }

    public static void receiveMod(MessageContext context, MenuTile address, int window, int session, byte[] state,
        String mod, int gui, int slots, Entry description) {
        receiveMod(context, address, window, session, state, mod, gui, slots, description, 0, 0);
    }

    public static void receiveMod(MessageContext context, MenuTile address, int window, int session, byte[] state,
        String mod, int gui, int slots, Entry description, int previousWindow, int previousSession) {
        receiveMod(
            context,
            address,
            window,
            session,
            state,
            mod,
            gui,
            slots,
            description,
            previousWindow,
            previousSession,
            address);
    }

    public static void receiveMod(MessageContext context, MenuTile address, int window, int session, byte[] state,
        String mod, int gui, int slots, Entry description, int previousWindow, int previousSession,
        MenuTile selection) {
        ClientPortals.enqueue(context, () -> {
            if (address != null) {
                var player = Minecraft.getMinecraft().thePlayer;
                if (player == null || !fresh(context, window, session)) return;
                PortalTileView previous = null;
                boolean opened = false;
                try {
                    var page = new Page(mod, gui, slots, description, previousWindow, previousSession, selection);
                    if (previousWindow == 0) {
                        var request = take(player, selection);
                        if (request != null && player.openContainer == player.inventoryContainer)
                            opened = open(player, address, window, session, state, page, request, null);
                    } else if (current != null && current.accepts(player, page)) {
                        var request = current.nextPage(player, address);
                        if (request != null) {
                            previous = current;
                            opened = open(player, address, window, session, state, page, request, previous);
                        }
                    }
                } catch (RuntimeException | LinkageError failure) {
                    ImmersivePortals.LOG.warn("Unable to open a portal menu", failure);
                } finally {
                    initializing = null;
                    building = null;
                    if (!opened && window > 0) decline(window, session);
                    if (!opened && previous != null) previous.release();
                }
            } else if (current != null && window == current.window && session == current.session) {
                try {
                    var tile = owner();
                    var player = Minecraft.getMinecraft().thePlayer;
                    if (tile != null && PortalMenuView.bound(player, player.openContainer)) {
                        var adapter = current.adapter;
                        PortalMenuView.invoke(player, player.openContainer, () -> {
                            adapter.update(tile, state);
                            return null;
                        });
                    }
                } catch (RuntimeException | LinkageError failure) {
                    ImmersivePortals.LOG.warn("Unable to update a portal menu", failure);
                    decline(window, session);
                }
            }
        });
    }

    private boolean accepts(EntityPlayer player, Page page) {
        return current == this && window == page.previousWindow()
            && session == page.previousSession()
            && adapter instanceof FmlMenu
            && adapter.mod()
                .getModId()
                .equals(page.mod())
            && player.openContainer == menu.get()
            && player.openContainer.windowId == window
            && displays(Minecraft.getMinecraft().currentScreen, player.openContainer);
    }

    private boolean displays(GuiScreen screen, Container container) {
        return screen != null
            && (display == null ? screen instanceof GuiContainer gui && gui.inventorySlots == container
                : screen == display.get());
    }

    private Request nextPage(EntityPlayer player, MenuTile address) {
        var target = PortalMenuView.context(player, player.openContainer);
        if (target == null || target.tile() != owner() || !address.matches(target.world(), target.tile())) return null;
        var aim = Aim.at(player.inventory.currentItem, target.hit());
        var request = Request.capture(player, target, aim);
        return request.matches(player, address) ? request : null;
    }

    private void release() {
        var client = Minecraft.getMinecraft();
        var player = client.thePlayer;
        var container = menu.get();
        try {
            if (player != null && container != null
                && player.openContainer == container
                && container.windowId == window) {
                if (displays(client.currentScreen, container)) player.closeScreenNoPacket();
                else player.openContainer = player.inventoryContainer;
            }
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn("Unable to close a rejected portal menu", failure);
        } finally {
            if (current == this) current = null;
            if (container != null) PortalMenuView.unbind(container);
        }
    }

    private static void decline(int window, int session) {
        var player = Minecraft.getMinecraft().thePlayer;
        if (player == null) return;
        if (current != null && current.window == window && current.session == session) current.release();
        PortalNetwork.sendToServer(new TileMenuAction(window, session, TileMenuAction.DECLINE, 0));
    }

    private static boolean open(EntityPlayer player, MenuTile address, int window, int session, byte[] state, Page page,
        Request request, PortalTileView previous) {
        building = new MenuWorld(address);
        if (!address.equals(page.selection())) {
            var source = page.selection();
            var provider = FmlMenu.provider(source.block());
            if (building.tile() == null || !source.block()
                .hasTileEntity(source.metadata())
                || provider == null
                || !provider.getModId()
                    .equals(page.mod())
                || provider != FmlMenu.provider(address.block())) return false;
            building.link(source);
        }
        var context = request.menu(building);
        return PortalTargets.invoke(
            context,
            () -> openScreen(player, address, window, session, state, page, request, context, previous));
    }

    private static boolean openScreen(EntityPlayer player, MenuTile address, int window, int session, byte[] state,
        Page page, Request request, PortalContext context, PortalTileView previous) {
        var tile = building.getTileEntity(address.x(), address.y(), address.z());
        TileMenuAdapter adapter;
        int guiId = page.gui();
        if (page.mod() != null) {
            var provider = Loader.instance()
                .getIndexedModList()
                .get(page.mod());
            if (tile == null && (state.length != 0 || page.description() != null)) return false;
            adapter = tile == null ? BlockMenu.forBlock(provider, guiId, address)
                : FmlMenu.create(provider, guiId, tile, state);
            if (adapter == null) return false;
            if (page.description() != null) FmlMenu.applyDescription(tile, page.description());
        } else {
            adapter = PortalTileMenus.adapter(address.block());
            if (adapter == null) return false;
            guiId = adapter.guiId(
                address,
                request.aim()
                    .side());
            if (guiId < 0) return false;
        }
        if (!adapter.accepts(address.block(), tile) || !address.matches(building, tile)) return false;
        adapter.update(tile, state);
        /*
         * Queue constructor packets until both the menu and slot count are accepted.
         */
        var setup = adapter instanceof TileMenuAdapter.Widgets ? new Setup(window, session, adapter, new ArrayList<>())
            : null;
        initializing = setup;
        var screen = NetworkRegistry.INSTANCE.getLocalGuiContainer(
            adapter.mod(),
            player,
            guiId,
            building,
            address.x(),
            adapter.guiY(address.y()),
            address.z());
        if (!(screen instanceof GuiScreen gui)) return false;
        boolean display = page.mod() != null && page.slots() == 0 && !(gui instanceof GuiContainer);
        Container menu;
        if (gui instanceof GuiContainer inventory) menu = inventory.inventorySlots;
        else if (display) menu = new FmlMenu.Display();
        else return false;
        if (menu == null || menu == player.inventoryContainer || menu == player.openContainer) return false;
        if (page.mod() != null && menu.inventorySlots.size() != page.slots() || !adapter.boundTo(menu, player, tile)
            || (previous == null
                ? player.openContainer != player.inventoryContainer || Minecraft.getMinecraft().currentScreen != null
                : !previous.accepts(player, page))
            || !request.matches(player, page.selection())
            || !address.matches(building, tile)) {
            menu.onContainerClosed(player);
            return false;
        }
        menu.windowId = window;
        var view = new PortalTileView(menu, adapter, window, session, display ? gui : null);
        current = view;
        PortalMenuView.bind(player, menu, tile, context.ray(), context, request.local());
        FMLCommonHandler.instance()
            .showGuiScreen(gui);
        if (Minecraft.getMinecraft().currentScreen != gui) return false;
        if (menu instanceof FmlMenu.Display && (player.openContainer == player.inventoryContainer
            || previous != null && player.openContainer == previous.menu.get())) player.openContainer = menu;
        if (current != view || player.openContainer != menu
            || menu.windowId != window
            || page.mod() != null && menu.inventorySlots.size() != page.slots()
            || !adapter.boundTo(menu, player, tile)
            || !request.matches(player, page.selection())
            || !address.matches(building, tile)) return false;
        initializing = null;
        return setup == null || setup.flush(menu);
    }

    public static TileMenuAdapter opening() {
        return initializing == null ? null : initializing.adapter();
    }

    public static boolean preparingWidgets() {
        return initializing != null;
    }

    protected static void carryWidgets(EntityPlayer player, int window, int session) {
        var menu = player.openContainer;
        if (menu instanceof NativeWidgets widgets && menu.windowId == window && widgets.ipclassic$widgetSession() == 0)
            widgets.ipclassic$bindWidgets(session);
    }

    public static void sendWidget(Container menu, int widget, ByteBuf data) {
        if (menu instanceof NativeWidgets widgets && widgets.ipclassic$widgetSession() != 0) {
            var player = Minecraft.getMinecraft().thePlayer;
            if (player == null || player.openContainer != menu) return;
            if (MenuWidgetMessage.accepts(data)) PortalNetwork.sendToServer(
                new MenuWidgetMessage.ToServer(menu.windowId, widgets.ipclassic$widgetSession(), widget, data));
            else player.closeScreen();
            return;
        }
        var setup = initializing;
        if (setup != null) {
            var message = MenuWidgetMessage.accepts(data)
                ? new MenuWidgetMessage.ToServer(setup.window(), setup.session(), widget, data)
                : null;
            setup.updates()
                .add(new Initial(menu, message));
            return;
        }
        var view = current;
        if (view == null || !(view.adapter instanceof TileMenuAdapter.Widgets)
            || view.menu.get() != menu
            || menu.windowId != view.window
            || owner() == null) return;
        if (MenuWidgetMessage.accepts(data)) {
            PortalNetwork.sendToServer(new MenuWidgetMessage.ToServer(view.window, view.session, widget, data));
        } else {
            decline(view.window, view.session);
        }
    }

    public static void widget(MessageContext context, int window, int session, int widget, byte[] payload) {
        ClientPortals.enqueue(context, () -> {
            var player = Minecraft.getMinecraft().thePlayer;
            if (player == null || player.openContainer.windowId != window || session == 0) return;
            var menu = player.openContainer;
            if (menu instanceof NativeWidgets widgets && widgets.ipclassic$widgetSession() == session) {
                try {
                    widgets.handleWidget(player, menu, widget, payload);
                } catch (RuntimeException | LinkageError failure) {
                    ImmersivePortals.LOG.warn("Unable to update a carried widget", failure);
                    if (player.openContainer == menu) player.closeScreen();
                }
                return;
            }
            var view = current;
            if (view == null || view.window != window
                || view.session != session
                || view.menu.get() != menu
                || !(view.adapter instanceof TileMenuAdapter.Widgets receiver)) return;
            try {
                if (owner() != null && PortalMenuView.bound(player, menu)) {
                    PortalMenuView.invoke(player, menu, () -> {
                        receiver.handleWidget(player, menu, widget, payload);
                        return null;
                    });
                }
            } catch (RuntimeException | LinkageError failure) {
                ImmersivePortals.LOG.warn("Unable to update a portal widget", failure);
                decline(window, session);
            }
        });
    }

    // Plain GuiScreen instances can dismiss themselves without calling EntityPlayer.closeScreen.
    public static void tick(Minecraft client) {
        if (pending != null && !pending.active(client.thePlayer)) pending = null;
        var view = current;
        if (view == null) return;
        var player = client.thePlayer;
        var menu = view.menu.get();
        if (menu == null || player == null || player.openContainer != menu || menu.windowId != view.window) {
            if (menu != null) PortalMenuView.unbind(menu);
            current = null;
            return;
        }
        if (client.currentScreen != null && (view.display == null || view.display.get() == client.currentScreen)) {
            if (!PortalMenuView.bound(player, menu)) decline(view.window, view.session);
            return;
        }
        current = null;
        PortalMenuView.unbind(menu);
        player.openContainer = player.inventoryContainer;
        PortalNetwork.sendToServer(new TileMenuAction(view.window, view.session, TileMenuAction.DECLINE, 0));
    }

    public static boolean matchesWindow(int window) {
        var player = Minecraft.getMinecraft().thePlayer;
        if (player == null || player.openContainer == null || player.openContainer.windowId == window) return true;
        if (last != null && last.window() == window
            && last.connection()
                .get() == player.sendQueue
            || MachineMenus.isolated(player.openContainer)
            || player.openContainer instanceof NativeWidgets widgets && widgets.ipclassic$widgetSession() != 0
            || PortalMenuView.bound(player, player.openContainer)) return false;
        return current == null || player.openContainer != current.menu.get()
            || player.openContainer.windowId != current.window;
    }

    public static void screen(GuiScreen screen, Runnable action) {
        var client = Minecraft.getMinecraft();
        var player = client.thePlayer;
        if (pending != null && client.currentScreen == screen) pending = null;
        if (player == null || player.openContainer == player.inventoryContainer
            || client.currentScreen != screen
            || player.worldObj != client.theWorld
            || building != null) {
            action.run();
            return;
        }
        var menu = player.openContainer;
        if (screen instanceof GuiContainer gui ? gui.inventorySlots != menu
            : current == null || current.menu.get() != menu || !current.displays(screen, menu)) {
            action.run();
            return;
        }
        PortalMenuView.invoke(player, menu, () -> {
            action.run();
            return null;
        });
    }

    public static TileEntity owner() {
        var player = Minecraft.getMinecraft().thePlayer;
        if (current == null || current.adapter == null
            || player == null
            || player.openContainer != current.menu.get()
            || player.openContainer.windowId != current.window) return null;
        var tile = current.adapter.owner(player.openContainer, player);
        return tile != null && tile.getWorldObj() instanceof MenuWorld ? tile : null;
    }

    public static boolean constructing() {
        return building != null;
    }

    public static World world(World fallback) {
        var client = Minecraft.getMinecraft();
        if (client == null || !client.func_152345_ab()
            || client.thePlayer == null
            || fallback != client.theWorld
            || fallback != client.thePlayer.worldObj) return fallback;
        if (building != null) return building;
        if (current != null && current.adapter instanceof BlockMenu) {
            var context = PortalMenuView.context(client.thePlayer, client.thePlayer.openContainer);
            if (context != null) return context.world();
        }
        var tile = owner();
        return tile == null ? fallback : tile.getWorldObj();
    }

    public static void configure(int key, int value) {
        configure(key, value, "");
    }

    public static void configure(int key, int value, String text) {
        if (owner() != null)
            PortalNetwork.sendToServer(new TileMenuAction(current.window, current.session, key, value, text));
    }

    public static boolean active(Class<? extends TileMenuAdapter> type) {
        return current != null && type.isInstance(current.adapter) && owner() != null;
    }

    public static TileMenuAdapter adapter(TileEntity tile) {
        return tile != null && owner() == tile ? current.adapter : null;
    }

    public static void sendPacket(ByteBuf data) {
        if (owner() != null && data.isReadable() && data.readableBytes() <= TileMenuAction.MAX_PAYLOAD)
            PortalNetwork.sendToServer(new TileMenuAction(current.window, current.session, data));
    }
}
