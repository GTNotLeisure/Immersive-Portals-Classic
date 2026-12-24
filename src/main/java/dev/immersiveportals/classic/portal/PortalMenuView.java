package dev.immersiveportals.classic.portal;

import java.lang.ref.WeakReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.World;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalContext;
import dev.immersiveportals.classic.api.client.PortalTargets;
import dev.immersiveportals.classic.client.EntityMenuWorld;
import dev.immersiveportals.classic.client.MenuWorld;
import dev.immersiveportals.classic.client.PortalTargeting;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;
import dev.immersiveportals.classic.net.UseMessage.Aim;
import dev.immersiveportals.classic.travel.TravelMessage;

public class PortalMenuView {

    private static final boolean DEBUG = Boolean.getBoolean("ipclassic.debugInteractions");
    private static final ThreadLocal<PortalMenuView> CHECKING = new ThreadLocal<>();
    private static PortalMenuView pending;

    private final WeakReference<EntityPlayer> player;
    private final WeakReference<TileEntity> tile;
    private final World standalone;
    private WeakReference<World> source;
    private boolean local;
    private final PortalRay ray;
    private final int clicked;
    private final Thread thread = Thread.currentThread();
    private final Pose pose;
    private WeakReference<Container> menu;
    private int window;
    private String provider;

    /*
     * Retain only geometry between calls to avoid keeping closed screens and worlds alive.
     */
    private record Pose(MovingObjectPosition hit, Warp transform, WeakReference<Object> part) {

        private static Pose capture(PortalContext context) {
            var hit = context.hit();
            var part = new WeakReference<>(hit.hitInfo);
            hit.hitInfo = null;
            return new Pose(hit, context.transform(), part);
        }
    }

    private PortalMenuView(EntityPlayer player, TileEntity tile, PortalRay ray, PortalContext context) {
        this.player = new WeakReference<>(player);
        this.tile = new WeakReference<>(tile);
        standalone = tile == null && context != null
            && (context.world() instanceof MenuWorld || context.world() instanceof EntityMenuWorld) ? context.world()
                : null;
        source = new WeakReference<>(player.worldObj);
        this.ray = ray;
        clicked = player.ticksExisted;
        pose = context != null && context.player() == player
            && context.source() == player.worldObj
            && context.ray() == ray
            && (standalone != null || tile != null && context.world() == tile.getWorldObj()
                && (context.atBlock(tile.xCoord, tile.yCoord, tile.zCoord)
                    || context.world() instanceof MenuWorld isolated && isolated.tile() == tile
                        && context.tile() == tile)) ? Pose.capture(context) : null;
    }

    public static void request(EntityPlayer player, PortalRay live, Aim aim) {
        request(player, live, aim, null);
    }

    public static void request(EntityPlayer player, PortalRay live, Aim aim, PortalContext context) {
        pending = null;
        if (live == null || aim.y() < 0 || !player.worldObj.isRemote || player.dimension != live.dimension()) return;
        var tile = player.worldObj.getTileEntity(aim.x(), aim.y(), aim.z());
        if (tile != null && !tile.isInvalid()) pending = new PortalMenuView(player, tile, live, context);
    }

    public static void bind(EntityPlayer player, Container menu, TileEntity tile, PortalRay ray) {
        bind(player, menu, tile, ray, null);
    }

    public static void bind(EntityPlayer player, Container menu, TileEntity tile, PortalRay ray,
        PortalContext context) {
        bind(player, menu, tile, ray, context, false);
    }

    public static void bind(EntityPlayer player, Container menu, TileEntity tile, PortalRay ray, PortalContext context,
        boolean local) {
        var view = new PortalMenuView(player, tile, ray, context);
        view.local = local;
        view.attach(menu);
        pending = view;
    }

    @SideOnly(Side.CLIENT)
    public static boolean local(EntityPlayer player, Container menu) {
        var view = pending;
        return view != null && view.local && view.matches(player, menu);
    }

    private void attach(Container menu) {
        this.menu = new WeakReference<>(menu);
        window = menu.windowId;
    }

    @SideOnly(Side.CLIENT)
    public static void nativePage(String mod, int window, int x, int y, int z, Runnable open) {
        var view = pending;
        var client = Minecraft.getMinecraft();
        var player = client.thePlayer;
        var owner = view == null ? null : view.tile.get();
        if (owner == null || view.thread != Thread.currentThread()
            || player == null
            || view.player.get() != player
            || window < 1
            || window > 100
            || owner.getWorldObj() != client.theWorld
            || player.worldObj != client.theWorld
            || view.source.get() != client.theWorld
            || owner.xCoord != x
            || owner.yCoord != y
            || owner.zCoord != z
            || !current(view.ray)) {
            open.run();
            return;
        }
        var original = player.openContainer;
        boolean eligible = view.menu == null
            ? original == player.inventoryContainer && client.currentScreen == null
                && player.ticksExisted - view.clicked <= 40
            : mod.equals(view.provider) && window != view.window
                && view.matches(player, original)
                && ownsSlots(player, original, owner)
                && client.currentScreen instanceof GuiContainer gui
                && gui.inventorySlots == original;
        open.run();
        /*
         * FML assigns the window ID after the screen opens. A failed or replaced GUI cannot inherit the binding.
         */
        if (!eligible || pending != view
            || player != client.thePlayer
            || player.worldObj != client.theWorld
            || owner.getWorldObj() != client.theWorld
            || owner.isInvalid()
            || !current(view.ray)
            || !client.theWorld.blockExists(x, y, z)
            || client.theWorld.getTileEntity(x, y, z) != owner) return;
        var next = player.openContainer;
        if (next == original || next == player.inventoryContainer
            || next.windowId != window
            || !(client.currentScreen instanceof GuiContainer gui)
            || gui.inventorySlots != next
            || !ownsSlots(player, next, owner)) return;
        view.provider = mod;
        view.attach(next);
    }

    private static boolean ownsSlots(EntityPlayer player, Container menu, TileEntity owner) {
        boolean found = false;
        for (int i = 0; i < menu.inventorySlots.size(); i++) {
            var slot = menu.getSlot(i);
            if (slot == null) return false;
            if (slot.inventory == owner) found = true;
            else if (slot.inventory instanceof TileEntity
                || slot.inventory instanceof InventoryPlayer inventory && inventory != player.inventory) return false;
        }
        return found;
    }

    public static void clear() {
        pending = null;
        CHECKING.remove();
    }

    @SideOnly(Side.CLIENT)
    public static boolean travel(EntityPlayer player, TravelMessage message) {
        var view = pending;
        if (view == null || view.menu == null
            || view.menu.get() != player.openContainer
            || view.player.get() != player
            || view.window != message.window()
            || view.window != player.openContainer.windowId) return false;
        view.source = new WeakReference<>(player.worldObj);
        view.local = message.approachesMenu();
        return view.matches(player, player.openContainer) && (view.local || current(view.ray));
    }

    public static void unbind(Container menu) {
        if (pending != null && pending.menu != null && pending.menu.get() == menu) pending = null;
    }

    protected static boolean projecting(EntityPlayer player, Container menu) {
        var view = CHECKING.get();
        return view != null && view == pending
            && view.menu != null
            && player != null
            && menu != null
            && menu.windowId == view.window
            && view.menu.get() == menu
            && player.openContainer == menu
            && view.player.get() == player
            && view.source.get() == player.worldObj;
    }

    public static boolean check(EntityPlayer player, Container menu, BooleanSupplier original) {
        return invoke(player, menu, original::getAsBoolean);
    }

    public static <T> T invoke(EntityPlayer player, Container menu, Supplier<T> action) {
        var view = pending;
        if (view == null || view.thread != Thread.currentThread()
            || !view.matches(player, menu)
            || !view.local && !current(view.ray)) return action.get();
        var previous = CHECKING.get();
        if (previous == view) return action.get();
        CHECKING.set(view);
        try {
            var tile = view.tile.get();
            return view.pose == null ? action.get() : view.project(player, tile, action);
        } finally {
            if (previous == null) CHECKING.remove();
            else CHECKING.set(previous);
        }
    }

    @SideOnly(Side.CLIENT)
    private static boolean current(PortalRay ray) {
        return PortalTargeting.current(ray);
    }

    @SideOnly(Side.CLIENT)
    private <T> T project(EntityPlayer player, TileEntity owner, Supplier<T> action) {
        return PortalTargets.invoke(snapshot(player, owner), action);
    }

    @SideOnly(Side.CLIENT)
    public static boolean bound(EntityPlayer player, Container menu) {
        var view = pending;
        return view != null && view.thread == Thread.currentThread()
            && view.menu != null
            && view.matches(player, menu)
            && (view.local || current(view.ray));
    }

    @SideOnly(Side.CLIENT)
    public static PortalContext context(EntityPlayer player, Container menu) {
        if (!bound(player, menu)) return null;
        var view = pending;
        var owner = view.tile.get();
        return view.pose == null ? null : view.snapshot(player, owner);
    }

    @SideOnly(Side.CLIENT)
    private PortalContext snapshot(EntityPlayer player, TileEntity owner) {
        var hit = PortalRay.copyHit(pose.hit());
        hit.hitInfo = pose.part()
            .get();
        /*
         * The selected part persists while the player can change position and facing.
         */
        var transform = local ? Warp.IDENTITY : pose.transform();
        return new PortalContext(
            player,
            player.worldObj,
            owner == null ? standalone : owner.getWorldObj(),
            ray,
            hit,
            owner,
            transform.applyPoint(PortalRay.eye(player)),
            transform.applyDirection(PortalRay.point(player.getLookVec()))
                .normalized(),
            transform);
    }

    private boolean matches(EntityPlayer player, Container menu) {
        if (player == null || menu == null
            || menu == player.inventoryContainer
            || this.menu == null && menu.windowId == 0
            || this.menu != null && (this.menu.get() != menu || menu.windowId != window)
            || this.player.get() != player
            || player.openContainer != menu
            || source.get() != player.worldObj) return false;
        if (standalone != null)
            return this.menu != null && pose != null && standalone.provider.dimensionId == ray.dimension();
        var owner = tile.get();
        if (owner == null || owner.isInvalid()) return false;
        var world = owner.getWorldObj();
        if (world == null || world.provider.dimensionId != ray.dimension()
            || (world != player.worldObj && this.menu == null)
            || !world.blockExists(owner.xCoord, owner.yCoord, owner.zCoord)
            || world.getTileEntity(owner.xCoord, owner.yCoord, owner.zCoord) != owner) return false;
        if (this.menu != null) return true;
        if (player.ticksExisted - clicked > 40) return false;
        for (int i = 0; i < menu.inventorySlots.size(); i++) {
            var slot = menu.getSlot(i);
            if (slot != null && slot.inventory == owner) {
                attach(menu);
                if (DEBUG) ImmersivePortals.LOG.info(
                    "Matched client portal menu {}#{} at {},{},{}",
                    menu.getClass()
                        .getName(),
                    menu.windowId,
                    owner.xCoord,
                    owner.yCoord,
                    owner.zCoord);
                return true;
            }
        }
        return false;
    }

    public static double distance(EntityPlayer player, Entity actor) {
        var view = CHECKING.get();
        if (view == null || view.local
            || actor == null
            || actor.worldObj != view.standalone
            || view.pose == null
            || view.pose.hit().entityHit != actor
            || !projecting(player, player.openContainer)) return -1;
        return view.ray.projectedDistanceSquared(player, new Vec3D(actor.posX, actor.posY, actor.posZ));
    }

    public static double distance(EntityPlayer player, double x, double y, double z) {
        var view = CHECKING.get();
        if (view == null || view.local || player == null || !projecting(player, player.openContainer)) return -1;
        if (view.standalone != null) {
            var hit = view.pose.hit();
            var actor = hit.entityHit;
            if (actor != null)
                return actor.posX == x && actor.posY == y && actor.posZ == z ? distance(player, actor) : -1;
            return MenuTile.contains(hit.blockX, hit.blockY, hit.blockZ, x, y, z)
                ? view.ray.projectedDistanceSquared(player, new Vec3D(x, y, z))
                : -1;
        }
        var owner = view.tile.get();
        if (owner == null || owner.isInvalid()) return -1;
        if (!MenuTile.contains(owner.xCoord, owner.yCoord, owner.zCoord, x, y, z)
            && !(owner.getWorldObj() instanceof MenuWorld world && world.attached(x, y, z))) return -1;
        return view.ray.projectedDistanceSquared(player, new Vec3D(x, y, z));
    }
}
