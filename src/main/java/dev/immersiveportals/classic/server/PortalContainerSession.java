package dev.immersiveportals.classic.server;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerEnchantment;
import net.minecraft.inventory.ContainerMerchant;
import net.minecraft.inventory.ContainerRepair;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.ForgeHooks;

import com.google.common.collect.MapMaker;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalRegistry.Watch;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.MachineMenus;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.net.PortalNetwork;
import dev.immersiveportals.classic.portal.MenuTile;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.server.PortalInteraction.Target;
import dev.immersiveportals.classic.server.PortalMenuTravel.Anchor;

public class PortalContainerSession {

    private static final boolean DEBUG = Boolean.getBoolean("ipclassic.debugInteractions");
    private static final Map<Container, PortalContainerSession> SESSIONS = new MapMaker().weakKeys()
        .makeMap();
    private static final ThreadLocal<Scope> CHECKING = new ThreadLocal<>();
    private static final ThreadLocal<Closing> RETURNING = new ThreadLocal<>();
    private static final Set<Class<? extends Container>> TEMPORARY_INPUTS = new HashSet<>(
        List.of(ContainerWorkbench.class, ContainerRepair.class, ContainerEnchantment.class, ContainerMerchant.class));

    private record Closing(EntityPlayerMP player, Container menu, boolean remote) {}

    private final UUID playerId;
    private final WeakReference<EntityPlayerMP> owner;
    private final int window;
    private PortalRay path;
    private final MovingObjectPosition opening;
    private Anchor anchor;
    private Target arrival;
    private final int dimension;
    private final int x;
    private final int y;
    private final int z;
    private final int side;
    private final int part;
    private final Block block;
    private final WeakReference<TileEntity> tile;
    private final WeakReference<Object> component;
    private final WeakReference<Entity> entity;
    private final List<Watch> watches = new ArrayList<>();
    private final Thread thread = Thread.currentThread();
    private boolean revoked;
    private boolean checked;
    private boolean checking;
    private boolean dispatching;
    private boolean allowPage;
    private Scope admitted;
    private Scope synchronizedMenu;
    private Runnable nextPage;

    /*
     * A window replaced inside a callback must lose the old projection immediately.
     */
    private record Scope(Target target, Container menu, PortalContainerSession session) {

        private Target current() {
            if (session == null) return target;
            var player = target.player();
            var entity = target.hit().entityHit;
            if (!session.matches(player, menu) || !player.isEntityAlive()
                || player.isPlayerSleeping()
                || player.worldObj == null
                || player.dimension != player.worldObj.provider.dimensionId
                || target.view() != null && target.view()
                    .source() != player.worldObj
                || entity != null && (!entity.isEntityAlive() || entity.worldObj != target.world())
                || target.tile() != null && (target.tile()
                    .isInvalid()
                    || target.tile()
                        .getWorldObj() != target.world()))
                return null;
            return target;
        }

        private void run(Runnable action) {
            boolean complete = false;
            try {
                complete = activate(this, () -> {
                    action.run();
                    return true;
                });
            } finally {
                if (!complete && session != null) session.revoke();
            }
        }
    }

    private PortalContainerSession(Target target) {
        playerId = target.player()
            .getUniqueID();
        owner = new WeakReference<>(target.player());
        window = target.player().openContainer.windowId;
        path = target.ray();
        dimension = target.ray()
            .dimension();
        var hit = target.hit();
        opening = hit.entityHit == null ? PortalRay.copyHit(hit) : null;
        x = hit.blockX;
        y = hit.blockY;
        z = hit.blockZ;
        side = hit.sideHit;
        part = PortalRay.part(hit);
        entity = hit.entityHit == null ? null : new WeakReference<>(hit.entityHit);
        block = target.block();
        var te = target.tile();
        tile = te == null ? null : new WeakReference<>(te);
        component = target.component() == null ? null : new WeakReference<>(target.component());
    }

    public static Target currentTarget() {
        var scope = CHECKING.get();
        return scope == null ? null : scope.current();
    }

    protected static PortalContainerSession travelSession(EntityPlayerMP player) {
        var session = SESSIONS.get(player.openContainer);
        return session != null && !session.checking && session.matches(player, player.openContainer) ? session : null;
    }

    protected TileEntity ownerTile() {
        return tile == null ? null : tile.get();
    }

    protected Entity ownerEntity() {
        return entity == null ? null : entity.get();
    }

    protected boolean local(EntityPlayerMP player) {
        return anchor != null && anchor.local() && dimension == player.dimension;
    }

    protected boolean approaching(EntityPlayerMP player, PortalFace face) {
        return !local(player) && component == null
            && path.parent() == null
            && path.face() == face
            && path.usable()
            && matches(player, player.openContainer);
    }

    protected MenuTile address(WorldServer world) {
        if (world.provider.dimensionId != dimension || entity != null || block == null) return null;
        var cell = new Cell(world, x, y, z);
        if (!cell.loaded() || cell.tile() != ownerTile() || world.getBlock(x, y, z) != block) return null;
        if (tile != null && tile.get() == null) return null;
        if (tile == null && block != Blocks.crafting_table && block != Blocks.anvil) return null;
        return MenuTile.at(world, x, y, z);
    }

    protected static boolean arrive(EntityPlayerMP player, TileEntity owner, Entity actor, Anchor anchor) {
        var menu = player.openContainer;
        var session = travelSession(player);
        Target landing = null;
        if (session == null) {
            if (anchor.local() || tracked(menu)) return false;
            landing = anchor.resolve(player, owner, actor, null, null);
            if (landing == null || player.openContainer != menu) return false;
            session = new PortalContainerSession(landing);
            SESSIONS.put(menu, session);
        } else if (session.ownerTile() != owner || session.ownerEntity() != actor) return false;
        session.unwatch();
        session.anchor = anchor;
        if (!anchor.local()) {
            if (landing == null) landing = anchor.resolve(player, owner, actor, session.path, session.opening);
            if (landing == null) return false;
            session.path = landing.ray();
            if (!session.observe(PortalRegistry.get(player.worldObj))) return false;
        }
        session.arrival = landing;
        try {
            return ForgeHooks.canInteractWith(player, menu) && session.matches(player, menu);
        } finally {
            session.arrival = null;
        }
    }

    protected static boolean anchored(Target target) {
        return anchor(target) != null;
    }

    protected static Anchor anchor(Target target) {
        var player = target.player();
        var session = SESSIONS.get(player.openContainer);
        if (session == null) return PortalTileMenus.reopening(target);
        var route = session.anchor;
        if (route == null || session.ownerTile() != target.tile()
            || session.ownerEntity() != target.hit().entityHit
            || !session.matches(player, player.openContainer)) return null;
        if (route.local()) return target.world() == player.worldObj ? route : null;
        return route.reverse() == target.ray()
            .face() ? route : null;
    }

    public static boolean projecting(EntityPlayerMP player, Container menu) {
        var scope = CHECKING.get();
        if (scope == null || scope.menu() != menu
            || scope.target()
                .player() != player
            || scope.current() == null) return false;
        return scope.session() != null || player.openContainer == player.inventoryContainer
            || player.openContainer == menu && PortalTileMenus.installing(player);
    }

    /**
     * A window may inspect its target during validation but cannot lend a projection yet.
     */
    public static boolean acting(EntityPlayerMP player) {
        var scope = CHECKING.get();
        return scope != null && (scope.session() == null ? scope.menu() != null && scope.menu() == player.openContainer
            && scope.target()
                .player() == player
            && PortalTileMenus.installing(player) : actionTarget(player) != null);
    }

    public static boolean retired(EntityPlayerMP player) {
        var scope = CHECKING.get();
        return scope != null && scope.session() != null
            && scope.target()
                .player() == player
            && scope.current() == null;
    }

    protected static Target actionTarget(EntityPlayerMP player) {
        var scope = CHECKING.get();
        if (scope == null || player == null || scope.menu() != player.openContainer) return null;
        var session = scope.session();
        return session != null && session.dispatching
            && !session.checking
            && scope.target()
                .player() == player ? scope.current() : null;
    }

    protected static boolean canOpen(Target target, Container menu) {
        var player = target.player();
        return player.openContainer == player.inventoryContainer && menu != player.inventoryContainer
            && currentTarget() == target
            && activate(new Scope(target, menu, null), () -> menu.canInteractWith(player));
    }

    protected static void initialize(Target target, Container menu) {
        new Scope(target, menu, null).run(() -> menu.addCraftingToCrafters(target.player()));
    }

    public static boolean remoteCallback(EntityPlayerMP player) {
        var closing = RETURNING.get();
        if (closing != null && closing.player() == player && closing.remote()) return true;
        var scope = CHECKING.get();
        if (scope == null || scope.target()
            .player() != player) return false;
        if (scope.session() == null) return PortalTileMenus.installing(player);
        var target = scope.target();
        return target.world() != player.worldObj || MachineMenus.isolated(scope.menu())
            || target.hit().entityHit != null && PortalEntityMenus.isolated(scope.menu());
    }

    protected static void changePage(EntityPlayerMP player, Runnable replace) {
        if (actionTarget(player) == null) return;
        var session = CHECKING.get()
            .session();
        if (session.allowPage && session.nextPage == null) session.nextPage = replace;
    }

    public static boolean nativePage(EntityPlayerMP player, World world, int x, int y, int z, Runnable action) {
        var target = actionTarget(player);
        if (target == null || target.world() != world
            || world != player.worldObj
            || target.tile() == null
            || !target.atBlock(x, y, z)
            || remoteCallback(player)) return false;
        var menu = player.openContainer;
        changePage(player, () -> {
            if (player.inventory.getItemStack() != null || !menu.isPlayerNotUsingContainer(player)
                || !tracked(menu, player)
                || !PortalStreaming.canOpenTile(player, x >> 4, z >> 4)
                || !target.menuCurrent()) return;
            var route = anchor(target);
            activate(target, () -> {
                action.run();
                return true;
            });
            var opened = player.openContainer;
            if (opened != menu && opened != player.inventoryContainer && !tracked(opened)) track(target, route);
        });
        return true;
    }

    public static boolean activate(Target target, BooleanSupplier action) {
        return activate(new Scope(target, null, null), action);
    }

    private static boolean activate(Scope scope, BooleanSupplier action) {
        var previous = CHECKING.get();
        CHECKING.set(scope);
        try {
            return action.getAsBoolean();
        } finally {
            if (previous == null) {
                CHECKING.remove();
                PortalInteraction.releaseProjection();
            } else CHECKING.set(previous);
        }
    }

    public static void track(Target target) {
        track(target, null);
    }

    protected static void track(Target target, Anchor route) {
        var player = target.player();
        var menu = player.openContainer;
        if (menu == player.inventoryContainer) return;
        try {
            var session = new PortalContainerSession(target);
            session.anchor = route;
            var previous = SESSIONS.put(menu, session);
            if (previous != null) previous.release();
            if ((route == null || !route.local()) && !session.observe(PortalRegistry.get(target.player().worldObj))) {
                target.player()
                    .closeScreen();
                return;
            }
            dispatch(player, menu, menu::detectAndSendChanges, false);
            if (!session.matches(player, menu) || SESSIONS.get(menu) != session) return;
            if (DEBUG) ImmersivePortals.LOG.info(
                "Opened portal menu {}#{} for {} in {} at {},{},{} with tile {}",
                menu.getClass()
                    .getName(),
                menu.windowId,
                session.playerId,
                session.dimension,
                session.x,
                session.y,
                session.z,
                session.tile == null ? null : session.tile.get());
        } catch (RuntimeException | LinkageError failure) {
            if (player.openContainer == menu) player.closeScreen();
            ImmersivePortals.LOG.warn("Unable to track a remote container", failure);
        }
    }

    private boolean observe(PortalRegistry registry) {
        for (var leg = path; leg != null; leg = leg.parent()) {
            var watch = registry.watch(
                leg.face()
                    .group(),
                this::revoke);
            if (watch == null) return false;
            watches.add(watch);
        }
        return true;
    }

    /*
     * Revoke access in the registry callback. Close outside any running slot transaction.
     */
    private void revoke() {
        if (revoked) return;
        revoked = true;
        var player = owner.get();
        if (player == null || SESSIONS.get(player.openContainer) != this) return;
        PortalNetwork.enqueue(player, () -> { if (SESSIONS.get(player.openContainer) == this) player.closeScreen(); });
    }

    private void release() {
        revoked = true;
        admitted = null;
        nextPage = null;
        unwatch();
    }

    private void unwatch() {
        for (var watch : watches) watch.close();
        watches.clear();
    }

    // Logout saves player data before setDead closes menus. Death must return temporary inputs before dropAllItems.
    public static void disconnect(EntityPlayerMP player) {
        PortalSigns.forget(player);
        if (tracked(player.openContainer)) player.closeContainer();
    }

    public static void close(EntityPlayerMP player, Runnable original) {
        var menu = player.openContainer;
        var previous = RETURNING.get();
        if (previous != null && previous.player() == player && previous.menu() == menu) return;
        var session = SESSIONS.remove(menu);
        boolean isolated = session != null
            && (MachineMenus.isolated(menu) || session.entity != null && PortalEntityMenus.isolated(menu));
        PortalTileMenus.closed(menu);
        if (session == null) {
            original.run();
            return;
        }
        session.release();
        RETURNING.set(new Closing(player, menu, isolated || session.dimension != player.dimension));
        try {
            var cursor = player.inventory.getItemStack();
            if (restore(player, cursor)) player.inventory.setItemStack(null);
            original.run();
            if (session.anchor != null && cursor != null && player.openContainer == player.inventoryContainer)
                player.updateHeldItem();
        } catch (RuntimeException | LinkageError failure) {
            if (player.openContainer == menu) player.openContainer = player.inventoryContainer;
            ImmersivePortals.LOG.warn("Unable to close a remote container", failure);
        } finally {
            if (previous == null) RETURNING.remove();
            else RETURNING.set(previous);
        }
        if (DEBUG) ImmersivePortals.LOG.info(
            "Closed portal menu {}#{}",
            menu.getClass()
                .getName(),
            menu.windowId);
    }

    public static boolean closing(EntityPlayerMP player, Container menu) {
        var closing = RETURNING.get();
        return closing != null && closing.player() == player && closing.menu() == menu;
    }

    /*
     * Register only menus that toss their temporary player inputs on close. Persistent storage stays with its owner.
     */
    public static void registerTemporaryInputs(Class<? extends Container> type) {
        TEMPORARY_INPUTS.add(type);
    }

    public static boolean returnInput(EntityPlayerMP player, ItemStack stack) {
        var menu = player.openContainer;
        return closing(player, menu) && TEMPORARY_INPUTS.contains(menu.getClass()) && restore(player, stack);
    }

    private static boolean restore(EntityPlayerMP player, ItemStack stack) {
        if (stack == null || stack.stackSize <= 0 || stack.getItem() == null) return false;
        var inventory = player.inventory;
        // Vanilla's creative insertion discards overflow. Keep it available for the native player-side toss.
        if (player.capabilities.isCreativeMode && inventory.getFirstEmptyStack() < 0) return false;
        try {
            inventory.addItemStackToInventory(stack);
        } catch (RuntimeException | LinkageError failure) {
            // A modded stack can fail during insertion. Let the native close path return any remainder.
            ImmersivePortals.LOG.warn("Unable to return a remote container item to the player inventory", failure);
        }
        return stack.stackSize == 0;
    }

    private boolean reject(String reason) {
        if (DEBUG) ImmersivePortals.LOG.info("Rejected portal menu for {} at {},{},{} ({})", playerId, x, y, z, reason);
        return false;
    }

    public static boolean tracked(Container menu) {
        return SESSIONS.containsKey(menu);
    }

    public static boolean tracked(Container menu, EntityPlayerMP player) {
        var session = SESSIONS.get(menu);
        return session != null && session.matches(player, menu);
    }

    private boolean matches(EntityPlayerMP player, Container menu) {
        return thread == Thread.currentThread() && !revoked
            && owner.get() == player
            && player.openContainer == menu
            && menu.windowId == window
            && playerId.equals(player.getUniqueID());
    }

    public static boolean validateClick(EntityPlayerMP player) {
        var menu = player.openContainer;
        if (menu == player.inventoryContainer) return true;
        var session = SESSIONS.get(menu);
        if (session == null) return true;
        if (session.thread != Thread.currentThread() || session.checking) return false;
        var scope = CHECKING.get();
        if (scope != null && scope.session() == session) return false;
        if (!session.revoked && ForgeHooks.canInteractWith(player, menu))
            return !session.revoked && player.openContainer == menu && SESSIONS.get(menu) == session;
        if (player.openContainer == menu && SESSIONS.get(menu) == session) player.closeScreen();
        return false;
    }

    /*
     * Use the validated ray for one action after the full Forge access check succeeds.
     */
    public static void dispatch(EntityPlayerMP player, Container menu, Runnable action) {
        dispatch(player, menu, action, true);
    }

    private static void dispatch(EntityPlayerMP player, Container menu, Runnable action, boolean allowPage) {
        var session = SESSIONS.get(menu);
        if (session == null || session.thread != Thread.currentThread()
            || session.checking
            || session.dispatching
            || player.openContainer != menu
            || session.owner.get() != player) return;
        session.dispatching = true;
        try {
            if (!validateClick(player)) return;
            if (allowPage && session.entity != null
                && !PortalEntityMenus.validAction(player, menu, session.ownerEntity())) {
                player.closeScreen();
                return;
            }
            var scope = session.admitted;
            session.admitted = null;
            if (scope == null || scope.current() == null || SESSIONS.get(menu) != session) return;
            session.allowPage = allowPage;
            scope.run(action);
            session.allowPage = false;
            session.settle(scope);
        } finally {
            session.finish(player, menu);
        }
    }

    private void settle(Scope scope) {
        var player = scope.target()
            .player();
        var menu = scope.menu();
        if (player.openContainer != menu || SESSIONS.get(menu) != this) return;
        if (!afterAction(scope)) {
            if (player.openContainer == menu && SESSIONS.get(menu) == this) player.closeScreen();
        } else if (nextPage != null) nextPage.run();
    }

    private void finish(EntityPlayerMP player, Container menu) {
        allowPage = false;
        nextPage = null;
        admitted = null;
        synchronizedMenu = null;
        dispatching = false;
        if (player.openContainer != menu && SESSIONS.remove(menu, this)) {
            PortalTileMenus.closed(menu);
            release();
        }
    }

    /*
     * Player API may move slot synchronization into localOnUpdate. Validate before either entry.
     */
    public static void update(EntityPlayerMP player, Container menu, Runnable tick) {
        var session = SESSIONS.get(menu);
        if (session == null || session.thread != Thread.currentThread() || session.checking || session.dispatching) {
            tick.run();
            return;
        }
        session.dispatching = true;
        try {
            validateClick(player);
            var scope = session.admitted;
            tick.run();
            if (scope != null && session.nextPage != null) session.settle(scope);
        } finally {
            session.finish(player, menu);
        }
    }

    public static void synchronize(EntityPlayerMP player, Container menu, Runnable action) {
        var session = SESSIONS.get(menu);
        if (session == null) {
            action.run();
            return;
        }
        if (session.thread != Thread.currentThread() || session.checking) return;
        if (!session.dispatching) {
            dispatch(player, menu, action, false);
            return;
        }
        var scope = session.admitted;
        if (scope == null || scope.target()
            .player() != player || scope.current() == null) return;
        session.admitted = null;
        session.allowPage = true;
        scope.run(action);
        session.allowPage = false;
        session.synchronizedMenu = scope;
    }

    /*
     * The same update already posted Forge's access event before exposing inventory changes.
     */
    public static boolean synchronizedAccess(EntityPlayerMP player, Container menu) {
        var session = SESSIONS.get(menu);
        if (session == null || !session.dispatching || session.checking || !session.matches(player, menu)) return false;
        var scope = session.synchronizedMenu;
        if (scope == null) return false;
        session.synchronizedMenu = null;
        return session.afterAction(scope);
    }

    private boolean afterAction(Scope scope) {
        var target = scope.target();
        checking = true;
        try {
            return scope.current() != null && valid(target)
                && activate(scope, () -> MachineMenus.validate(scope.menu(), target.player()))
                && publish(scope);
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn("Unable to recheck a remote container after an action", failure);
            return false;
        } finally {
            checking = false;
        }
    }

    private boolean publish(Scope scope) {
        var target = scope.target();
        if (scope.current() == null || SESSIONS.get(scope.menu()) != this || !target.menuCurrent() || !valid(target))
            return reject("changed in container callback");
        path = target.ray();
        PortalTileMenus.publish(scope.menu(), target.player());
        return true;
    }

    public static boolean check(EntityPlayerMP player, Container menu, BooleanSupplier original) {
        var session = SESSIONS.get(menu);
        if (session == null) return original.getAsBoolean();
        if (session.checking || !session.matches(player, menu) || !PortalInteraction.enabled(player))
            return session.reject("player state");
        session.checking = true;
        try {
            var target = session.resolve(player);
            if (target == null || !target.ray()
                .samePath(session.path)) return session.reject("route changed");
            if (!session.valid(target)) return false;
            var scope = new Scope(target, menu, session);
            boolean allowed = activate(
                scope,
                () -> original.getAsBoolean() && scope.current() != null && MachineMenus.validate(menu, player));
            if (allowed) {
                if (!session.publish(scope)) return false;
                if (session.dispatching) session.admitted = scope;
            }
            if (DEBUG && (!session.checked || !allowed)) {
                session.checked = true;
                ImmersivePortals.LOG.info(
                    "Portal menu {}#{} passed native check={} projected distance squared={}",
                    menu.getClass()
                        .getName(),
                    menu.windowId,
                    allowed,
                    projected(target, new Vec3D(session.x + 0.5, session.y + 0.5, session.z + 0.5)));
            }
            return allowed;
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn("Closing an incompatible remote container", failure);
            return false;
        } finally {
            session.checking = false;
        }
    }

    private Target resolve(EntityPlayerMP player) {
        if (arrival != null) {
            var landing = arrival;
            arrival = null;
            return landing;
        }
        if (anchor != null) return anchor.resolve(player, ownerTile(), ownerEntity(), path, opening);
        var target = PortalInteraction.resolve(
            player,
            path.face()
                .portal()
                .id(),
            false);
        if (target != null || component != null
            || entity != null && PortalEntityMenus.owner(player, player.openContainer) != ownerEntity()) return target;
        return PortalInteraction.approaching(player, path);
    }

    private boolean valid(Target target) {
        if (dimension != target.ray()
            .dimension()) return reject("dimension changed");
        var world = target.world();
        var player = target.player();
        if (entity != null) {
            var owner = entity.get();
            if (owner == null || owner != target.hit().entityHit
                || !owner.isEntityAlive()
                || owner.worldObj != world
                || owner.dimension != dimension
                || !PortalEntityMenus.validOwner(player, player.openContainer, owner)
                || world.getEntityByID(owner.getEntityId()) != owner) return reject("entity changed");
            int ex = MathHelper.floor_double(owner.posX), ez = MathHelper.floor_double(owner.posZ);
            return Protection.allowUse(player, world, ex, MathHelper.floor_double(owner.posY), ez)
                && Protection.allowItem(player, world, ex, ez);
        }
        if (!target.atBlock(x, y, z) || target.hit().sideHit != side || PortalRay.part(target.hit()) != part)
            return reject("different target");
        if (component == null ? target.component() != null
            : target.component() == null || component.get() != target.component()) return reject("replaced part");
        if (!PortalInteraction.canAccess(target) || !Protection.allowItem(player, world, x, z))
            return reject("protected");
        // A streamed exit can be in this dimension too. Only an isolated menu owns a separate client tile.
        if (anchor == null && world == player.worldObj
            && PortalInteraction.needsClientTile(world, block, x, y, z)
            && !PortalStreaming.canOpenTile(player, x >> 4, z >> 4)
            && !MachineMenus.isolated(player.openContainer)) return reject("chunk not watched");
        /*
         * Look up the existing tile without creating a replacement for a removed one.
         */
        var present = new Cell(world, x, y, z).tile();
        if (present != target.tile()) return reject("tile changed during check");
        if (tile != null) {
            if (present == null || present != tile.get()) return reject("replaced tile");
        } else if (present != null) return reject("new tile");
        var current = world.getBlock(x, y, z);
        if (current == block || (block == Blocks.furnace || block == Blocks.lit_furnace)
            && (current == Blocks.furnace || current == Blocks.lit_furnace)) return true;
        return reject("replaced block");
    }

    protected static Target projection() {
        var scope = CHECKING.get();
        return scope == null ? PortalInteraction.currentTarget() : scope.current();
    }

    public static double distance(EntityPlayerMP player, double x, double y, double z) {
        var target = projection();
        if (target == null || player != target.player()) return -1;
        var hit = target.hit();
        var entity = hit.entityHit;
        if (entity != null) {
            if (entity.worldObj != target.world() || x != entity.posX || y != entity.posY || z != entity.posZ)
                return -1;
            return projected(target, new Vec3D(x, y, z));
        }
        if (MenuTile.contains(hit.blockX, hit.blockY, hit.blockZ, x, y, z) || PortalTileMenus.attached(player, x, y, z))
            return projected(target, new Vec3D(x, y, z));
        double dx = Math.abs(x - hit.blockX - 0.5);
        double dz = Math.abs(z - hit.blockZ - 0.5);
        if (y != hit.blockY + 0.5 || dx + dz != 1 || dx != (int) dx) return -1;
        var world = target.world();
        var block = world.getBlock(hit.blockX, hit.blockY, hit.blockZ);
        int bx = MathHelper.floor_double(x), bz = MathHelper.floor_double(z);
        if (block != Blocks.chest && block != Blocks.trapped_chest || !world.blockExists(bx, hit.blockY, bz)
            || world.getBlock(bx, hit.blockY, bz) != block
            || !Protection.allowUse(player, world, bx, hit.blockY, bz)) return -1;
        return projected(target, new Vec3D(x, y, z));
    }

    public static double distance(EntityPlayerMP player, Entity entity) {
        var target = projection();
        if (target == null || target.player() != player
            || entity == null
            || target.hit().entityHit != entity
            || entity.worldObj != target.world()) return -1;
        return projected(target, new Vec3D(entity.posX, entity.posY, entity.posZ));
    }

    /**
     * A villager checks its customer outside the menu tick. Reuse only this pair's route.
     */
    public static double tradeDistance(EntityVillager villager, Entity customer) {
        if (!(customer instanceof EntityPlayerMP player) || !(player.openContainer instanceof ContainerMerchant menu))
            return -1;
        var session = SESSIONS.get(menu);
        if (session == null || !session.matches(player, menu)
            || session.ownerEntity() != villager
            || PortalEntityMenus.owner(player, menu) != villager
            || !PortalInteraction.enabled(player)
            || !villager.isEntityAlive()
            || villager.worldObj == null
            || villager.worldObj.provider.dimensionId != session.dimension
            || villager.worldObj.getEntityByID(villager.getEntityId()) != villager) return -1;
        return projected(player, session.path, session.anchor, new Vec3D(villager.posX, villager.posY, villager.posZ));
    }

    private static double projected(Target target, Vec3D position) {
        return projected(target.player(), target.ray(), anchor(target), position);
    }

    private static double projected(EntityPlayerMP player, PortalRay ray, Anchor route, Vec3D position) {
        if (route != null) {
            if (route.local()) return -1;
            return ray.transform()
                .applyPoint(new Vec3D(player.posX, player.posY, player.posZ))
                .distanceSquaredTo(position);
        }
        return ray.projectedDistanceSquared(player, position);
    }
}
