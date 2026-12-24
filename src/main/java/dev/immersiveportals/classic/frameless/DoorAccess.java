package dev.immersiveportals.classic.frameless;

import java.util.UUID;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.entity.player.PlayerInteractEvent.Action;

import cpw.mods.fml.common.eventhandler.Event.Result;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.editor.PortalAnchor;
import dev.immersiveportals.classic.frameless.DoorReply.Status;
import dev.immersiveportals.classic.portal.LoadedRay;
import dev.immersiveportals.classic.server.SavedColumns;

public class DoorAccess {

    private static final int FLOATING_REACH = DoorPlacement.MAX_DISTANCE + 1;

    private DoorAccess() {}

    public static boolean enabled(int dimension) {
        return DimensionManager.isDimensionRegistered(dimension) && (dimension != -1 || MinecraftServer.getServer()
            .getAllowNether());
    }

    public static boolean local(EntityPlayerMP player, DoorSite site) {
        return Double.isFinite(distanceSquared(site, player.dimension, PortalAnchor.eye(player)));
    }

    private static double distanceSquared(DoorSite site, int dimension, Vec3D eye) {
        if (site == null || !site.valid() || site.dimension() != dimension) return Double.POSITIVE_INFINITY;
        int reach = site.floating() ? FLOATING_REACH : 22;
        double distance = site.base()
            .distanceSquaredTo(eye);
        return distance <= reach * reach ? distance : Double.POSITIVE_INFINITY;
    }

    /**
     * A distant selection stays available for pairing while air clicks return to ordinary placement.
     */
    public static DoorEndpoint remembered(EntityPlayer player, DoorEndpoint selected) {
        if (selected == null || selected.launcher()
            || !selected.owner()
                .equals(player.getUniqueID()))
            return null;
        var eye = PortalAnchor.eye(player);
        double here = distanceSquared(selected.site(), player.dimension, eye);
        double other = distanceSquared(selected.other(), player.dimension, eye);
        if (!Double.isFinite(Math.min(here, other))) return null;
        var nearest = other < here ? selected.opposite() : selected;
        var center = nearest.site()
            .frame(nearest.settings(), nearest.centered())
            .origin();
        return PortalAnchor.clearPath(player, center) ? nearest : null;
    }

    public static boolean allowAim(EntityPlayerMP player, DoorAim aim) {
        if (aim == null) return false;
        var held = player.getHeldItem();
        var site = aim.site();
        if (held == null || !site.valid()) return false;
        var world = DimensionManager.getWorld(site.dimension());
        if (world == null || !world.blockExists(site.x(), site.y(), site.z())) return false;
        if (aim.segments()
            .isEmpty()) {
            if (world != player.worldObj || !local(player, site)) return false;
            if (site.floating() ? !PortalAnchor.clearPath(player, site.base())
                : LoadedRay.loaded(world, PortalAnchor.eye(player), site.base()) < 1) return false;
        }
        var hit = aim.hit();
        if (hit == null) return Protection.allowItem(player, world, site.x(), site.z());
        int x = hit.blockX, y = hit.blockY, z = hit.blockZ;
        if (!world.blockExists(x, y, z) || !player.canPlayerEdit(x, y, z, hit.sideHit, held)
            || !Protection.allowUse(player, world, x, y, z)
            || !Protection.allowItem(player, world, x, z)) return false;
        var block = world.getBlock(x, y, z);
        int meta = world.getBlockMetadata(x, y, z);
        var tile = world.getTileEntity(x, y, z);
        var event = ForgeEventFactory.onPlayerInteract(player, Action.RIGHT_CLICK_BLOCK, x, y, z, hit.sideHit, world);
        return !event.isCanceled() && event.useItem != Result.DENY
            && event.useBlock != Result.DENY
            && player.getHeldItem() == held
            && player.isEntityAlive()
            && world.blockExists(x, y, z)
            && world.getBlock(x, y, z) == block
            && world.getBlockMetadata(x, y, z) == meta
            && world.getTileEntity(x, y, z) == tile
            && player.canPlayerEdit(x, y, z, hit.sideHit, held)
            && Protection.allowUse(player, world, x, y, z)
            && Protection.allowItem(player, world, x, z)
            && DimensionManager.getWorld(site.dimension()) == world
            && aim.routeIntact(player);
    }

    /**
     * Only restore a site previously authorized by the server, never a speculative preview.
     */
    public static WorldServer saved(DoorSite site, DoorSettings settings) {
        if (!site.valid() || !enabled(site.dimension())) return null;
        var world = DimensionManager.getWorld(site.dimension());
        if (world == null) {
            DimensionManager.initDimension(site.dimension());
            world = DimensionManager.getWorld(site.dimension());
        }
        if (world == null) return null;
        var footprint = new DoorFootprint(site, settings, DoorSite.centered(site, null));
        int rx = footprint.radiusX(0), rz = footprint.radiusZ(0);
        // A wall needs the free slice and its backing, never a speculative column in front.
        int dx = site.mounted() ? -site.face().offsetX : 0;
        int dz = site.mounted() ? -site.face().offsetZ : 0;
        return SavedColumns.restore(
            world,
            (site.x() - rx + Math.min(dx, 0)) >> 4,
            (site.z() - rz + Math.min(dz, 0)) >> 4,
            (site.x() + rx + Math.max(dx, 0)) >> 4,
            (site.z() + rz + Math.max(dz, 0)) >> 4) ? world : null;
    }

    public static Status inspect(EntityPlayerMP player, DoorSite site, DoorSettings settings, boolean centered,
        UUID ignored) {
        return inspect(player, site, settings, centered, ignored, null);
    }

    private static Status inspect(EntityPlayerMP player, DoorSite site, DoorSettings settings, boolean centered,
        UUID editing, UUID partner) {
        if (!site.valid() || !enabled(site.dimension())) return Status.WORLD;
        var world = DimensionManager.getWorld(site.dimension());
        if (world == null || !world.blockExists(site.x(), site.y(), site.z())) return Status.UNLOADED;
        if (settings.range() == FramelessShape.LONG_RANGE && site.horizontal()
            && !DoorSpace.flat(world, site, settings, false)) return Status.BLOCKED;
        if (!Protection.allowItem(player, world, site.x(), site.z())
            || !Protection.allowEdit(player, world, site.x(), site.y(), site.z())) return Status.DENIED;
        var center = site.frame(settings, centered)
            .origin();
        var nearby = PortalRegistry.get(world)
            .nearby(site.dimension(), center, 16);
        var status = DoorSpace.validate(world, player, site, settings, centered, nearby, editing);
        if (status != Status.OK) return status;
        return DoorLedger.get(world)
            .obstructs(site, settings, centered, editing, partner) ? Status.OVERLAP : Status.OK;
    }

    public static Status check(EntityPlayerMP player, DoorEndpoint door, UUID ignored) {
        var result = checkSite(player, door, ignored);
        return result == Status.OK ? checkPeer(player, door, ignored) : result;
    }

    public static Status checkSite(EntityPlayerMP player, DoorEndpoint door, UUID ignored) {
        var result = inspect(player, door.site(), door.settings(), door.centered(), ignored, door.id());
        if (result != Status.OK || door.other() == null) return result;
        return DoorSpace.overlaps(door.site(), door.other(), door.settings()) ? Status.OVERLAP : Status.OK;
    }

    public static Status checkPeer(EntityPlayerMP player, DoorEndpoint door, UUID ignored) {
        var peer = door.other();
        if (peer == null) return Status.OK;
        if (saved(peer, door.settings()) == null) return Status.UNLOADED;
        return inspect(player, peer, door.settings(), door.centered(), ignored, door.id());
    }
}
