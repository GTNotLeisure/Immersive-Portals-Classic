package dev.immersiveportals.classic.server;

import java.util.Map;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerChest;
import net.minecraft.inventory.ContainerEnchantment;
import net.minecraft.inventory.ContainerRepair;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.inventory.IInventory;
import net.minecraft.inventory.InventoryLargeChest;
import net.minecraft.inventory.Slot;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;

import com.google.common.collect.MapMaker;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.MachineMenus;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.portal.MenuTile;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.portal.TileMenuAdapter.NativeWidgets;
import dev.immersiveportals.classic.server.PortalInteraction.Target;
import dev.immersiveportals.classic.server.PortalInteraction.View;
import dev.immersiveportals.classic.travel.PortalTravel.PlayerMoves;

public class PortalMenuTravel {

    private static final Map<Container, MenuTile> BLOCK_WINDOWS = new MapMaker().weakKeys()
        .makeMap();

    private final Container menu;
    private final int window;
    private final TileEntity owner;
    private final Entity actor;
    private final PortalFace crossed;
    private final Anchor anchor;

    private PortalMenuTravel(Container menu, TileEntity owner, Entity actor, PortalFace crossed, Anchor anchor) {
        this.menu = menu;
        this.window = menu.windowId;
        this.owner = owner;
        this.actor = actor;
        this.crossed = crossed;
        this.anchor = anchor;
    }

    /*
     * Recipe slots have no tile, and a double chest exposes one composite inventory for both halves.
     */
    public static void remember(EntityPlayerMP player, int x, int y, int z) {
        var menu = player.openContainer;
        if (!PortalConfig.seamlessTravel || menu == player.inventoryContainer
            || menu.windowId <= 0
            || PortalContainerSession.tracked(menu)) return;
        var world = player.getServerForPlayer();
        var block = world.getBlock(x, y, z);
        if (menu.getClass() == ContainerWorkbench.class && block == Blocks.crafting_table
            || menu.getClass() == ContainerRepair.class && block == Blocks.anvil
            || menu.getClass() == ContainerEnchantment.class && block == Blocks.enchanting_table
            || menu instanceof ContainerChest chest
                && chest.getLowerChestInventory() instanceof InventoryLargeChest pair
                && (block == Blocks.chest || block == Blocks.trapped_chest)
                && new Cell(world, x, y, z).tile() instanceof IInventory half
                && pair.isPartOfLargeChest(half)) {
            BLOCK_WINDOWS.putIfAbsent(menu, MenuTile.at(world, x, y, z));
        }
    }

    public static PortalMenuTravel prepare(EntityPlayerMP player, PortalFace face, WorldServer destination) {
        var menu = player.openContainer;
        if (!PortalConfig.seamlessTravel || !PortalInteraction.enabled(player)
            || menu == player.inventoryContainer
            || menu.windowId <= 0
            || menu instanceof NativeWidgets widgets && !PortalTileMenus.active(menu)
                && widgets.ipclassic$widgetOwner() == null
            || !menu.isPlayerNotUsingContainer(player)) return null;
        var registry = PortalRegistry.get(player.worldObj);
        if (!registry.current(face) || !face.group()
            .visibleTo(player.getUniqueID())) return null;
        var session = PortalContainerSession.travelSession(player);
        if (session == null && PortalContainerSession.tracked(menu)) return null;
        var actor = session == null ? PortalEntityMenus.owner(player, menu) : session.ownerEntity();
        if (session != null) {
            if (session.approaching(player, face)) {
                if (actor != null) return entityWindow(player, actor, destination, face, null);
                var address = session.address(destination);
                return address == null ? null
                    : new PortalMenuTravel(menu, session.ownerTile(), null, face, new Anchor(null, address));
            }
            if (!session.local(player)) return null;
        }
        if (!face.group()
            .twoWay()) return null;
        var reverse = returnFace(registry, face);
        if (reverse == null) return null;
        var world = player.getServerForPlayer();
        if (actor != null) return entityWindow(player, actor, world, face, reverse);
        var address = session == null ? BLOCK_WINDOWS.get(menu) : session.address(world);
        TileEntity tile;
        if (address != null) {
            tile = new Cell(world, address.x(), address.y(), address.z()).tile();
            if (!address.matches(world, tile)) return null;
        } else {
            if (session != null) return null;
            tile = nativeOwner(player, menu);
            if (tile == null || tile.getWorldObj() != world
                || tile.isInvalid()
                || new Cell(world, tile.xCoord, tile.yCoord, tile.zCoord).tile() != tile) return null;
            address = MenuTile.at(world, tile.xCoord, tile.yCoord, tile.zCoord);
        }
        return new PortalMenuTravel(menu, tile, null, face, new Anchor(reverse, address));
    }

    private static PortalMenuTravel entityWindow(EntityPlayerMP player, Entity actor, WorldServer world,
        PortalFace face, PortalFace reverse) {
        if (!PortalEntityMenus.current(player, world, actor)) return null;
        return new PortalMenuTravel(
            player.openContainer,
            null,
            actor,
            face,
            new Anchor(reverse, null, actor.dimension));
    }

    private static PortalFace returnFace(PortalRegistry registry, PortalFace face) {
        for (var reverse : registry.faces(face.group())) {
            if (reverse.role() == face.role()
                .paired() && reverse.portal()
                    .hasFlag(PortalFlags.INTERACTABLE)
                && !reverse.portal()
                    .hasFlag(PortalFlags.MIRROR))
                return reverse;
        }
        return null;
    }

    private static TileEntity nativeOwner(EntityPlayerMP player, Container menu) {
        var owner = menu instanceof NativeWidgets widgets ? widgets.ipclassic$widgetOwner()
            : MachineMenus.nativeOwner(menu, player);
        for (Object entry : menu.inventorySlots) {
            if (!(entry instanceof Slot slot)) return null;
            if (slot.inventory instanceof InventoryPlayer inventory && inventory != player.inventory) return null;
            if (slot.inventory instanceof TileEntity tile) {
                if (owner != null && owner != tile) return null;
                owner = tile;
            }
        }
        return owner != null ? owner : PortalTileMenus.nativeOwner(menu, player);
    }

    public boolean current(EntityPlayerMP player) {
        return player.openContainer == menu && menu.windowId == window
            && (owner == null || !owner.isInvalid())
            && (!(menu instanceof NativeWidgets widgets) || PortalTileMenus.active(menu)
                || owner != null && widgets.ipclassic$widgetOwner() == owner)
            && (actor == null
                || PortalEntityMenus.current(player, DimensionManager.getWorld(anchor.dimension()), actor))
            && PortalRegistry.get(player.worldObj)
                .current(crossed);
    }

    public int window() {
        return anchor.local() ? window : -window;
    }

    public int widgetSession() {
        return PortalTileMenus.carryWidgets(menu);
    }

    /*
     * Another C03 may tick the open window after an accepted crossing but before the server transfers the player.
     */
    protected static Vec3D approach(EntityPlayerMP player, PortalFace face) {
        if (!PortalConfig.seamlessTravel || player.ridingEntity != null
            || player.riddenByEntity != null
            || !(player.playerNetServerHandler instanceof PlayerMoves moves)) return null;
        var path = moves.ipclassic$acceptedMoves(player.mcServer.getTickCounter());
        if (path == null || path.size() < 2 || !path.within(player.theItemInWorldManager.getBlockReachDistance()))
            return null;
        var registry = PortalRegistry.get(player.worldObj);
        var portal = face.portal();
        if (!registry.current(face) || !portal.hasFlag(PortalFlags.TELEPORTABLE | PortalFlags.INTERACTABLE)
            || portal.hasFlag(PortalFlags.CLOSING)
            || portal.hasFlag(PortalFlags.MIRROR)
            || !face.group()
                .visibleTo(player.getUniqueID()))
            return null;
        for (int i = path.size() - 1; i > 0; i--) {
            if (!path.accepted(i) || path.revision(i) != registry.revision()) return null;
            var from = path.point(i - 1);
            if (Double.isFinite(portal.crossingFraction(from, path.point(i), 0))) return from;
        }
        return null;
    }

    public void arrive(EntityPlayerMP player) {
        if (player.openContainer != menu || menu.windowId != window) return;
        if (!current(player) || !PortalContainerSession.arrive(player, owner, actor, anchor)) {
            if (player.openContainer == menu) player.closeScreen();
        }
    }

    /*
     * A window follows its device. A return route must use the real, still-interactive reverse face.
     */
    protected record Anchor(PortalFace reverse, MenuTile address, int dimension) {

        private Anchor(PortalFace reverse, MenuTile address) {
            this(reverse, address, address.dimension());
        }

        protected boolean local() {
            return reverse == null;
        }

        protected Target resolve(EntityPlayerMP player, TileEntity tile, Entity actor, PortalRay path,
            MovingObjectPosition opening) {
            var world = DimensionManager.getWorld(dimension);
            if (world == null) return null;
            if (address == null) {
                if (!PortalEntityMenus.current(player, world, actor)) return null;
            } else if (tile == null ? !address.matches(world, null)
                : tile.isInvalid() || tile.getWorldObj() != world
                    || new Cell(world, address.x(), address.y(), address.z()).tile() != tile)
                return null;
            if (local()) {
                if (player.worldObj != world) return null;
                return new Target(player, world, path, actor == null ? opening : new MovingObjectPosition(actor));
            }
            var registry = PortalRegistry.get(player.worldObj);
            var portal = reverse.portal();
            if (!registry.current(reverse) || !reverse.group()
                .visibleTo(player.getUniqueID())
                || !portal.dimension()
                    .equals(Integer.toString(player.dimension)))
                return null;
            var eye = PortalRay.eye(player);
            var center = actor == null ? new Vec3D(address.x() + 0.5, address.y() + 0.5, address.z() + 0.5)
                : PortalEntityMenus.center(actor);
            var warped = portal.warp()
                .inverse()
                .applyPoint(center);
            var origin = eye;
            double fraction = portal.crossingFraction(origin, warped, 0);
            if (!Double.isFinite(fraction)) {
                origin = approach(player, reverse);
                if (origin == null) return null;
                fraction = portal.crossingFraction(origin, warped, 0);
                if (!Double.isFinite(fraction)) return null;
            }
            var hit = origin.lerp(warped, fraction);
            var start = portal.warp()
                .applyPoint(hit);
            double length = start.distanceTo(center);
            var ray = new PortalRay(reverse, hit, start, center, length, actor == null ? 0 : length, null);
            if (!PortalInteraction.loaded(player.getServerForPlayer(), eye, hit)
                || !PortalInteraction.loaded(world, ray)
                || !ray.clearEntrance(player, eye, false)) return null;
            var block = ray.traceBlocks(world, false, player);
            if (actor != null) {
                opening = ray.pick(player, PortalRay.candidates(world, player, start, center), block);
                if (opening == null || opening.entityHit != actor) return null;
            } else if (block == null || block.blockX != address.x()
                || block.blockY != address.y()
                || block.blockZ != address.z()) return null;
            var view = new View(
                player.worldObj,
                eye,
                PortalRay.point(player.getLookVec()),
                Math.min(16, player.theItemInWorldManager.getBlockReachDistance()),
                player.theItemInWorldManager.isCreative(),
                registry.revision());
            return new Target(player, world, ray, opening == null ? block : opening, view);
        }
    }
}
