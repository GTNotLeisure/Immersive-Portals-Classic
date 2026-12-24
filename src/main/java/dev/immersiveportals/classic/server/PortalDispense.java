package dev.immersiveportals.classic.server;

import java.util.UUID;
import java.util.function.Supplier;

import net.minecraft.dispenser.IBlockSource;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityTNTPrimed;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntityDispenser;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.travel.NetherPortals;
import dev.immersiveportals.classic.travel.PortalContact;
import dev.immersiveportals.classic.travel.PortalPickup;
import dev.immersiveportals.classic.travel.PortalProjectiles;
import dev.immersiveportals.classic.travel.PortalTravel;

public class PortalDispense {

    private static final ThreadLocal<PortalDispense> ACTIVE = new ThreadLocal<>();
    private static final int ACCESS = PortalFlags.VISIBLE | PortalFlags.TELEPORTABLE | PortalFlags.INTERACTABLE;
    private final Cell source;
    private final TileEntityDispenser tile;
    private final ForgeDirection side;
    private final Vec3D center;
    private final Item input;
    private final long revision;
    private Entity created;
    private Vec3D createdAt;
    private UUID createdId;
    private int networkId;
    private boolean ambiguous;

    private PortalDispense(Cell source, TileEntityDispenser tile, ForgeDirection side, Item input) {
        this.source = source;
        this.tile = tile;
        this.side = side;
        this.center = new Vec3D(source.x() + .5, source.y() + .5, source.z() + .5);
        this.input = input;
        this.revision = PortalRegistry.get(source.world())
            .revision();
    }

    private record Crossing(PortalFace face, double fraction) {}

    public record Launch(Cell source, TileEntityDispenser tile, ForgeDirection side, Vec3D start, Vec3D end,
        WorldServer target, PortalFace face, long revision, Entity entity, int networkId, UUID uuid, Vec3D createdAt) {

        private boolean current(WorldServer world) {
            var origin = source.world();
            return world != null && target == world
                && PortalConfig.useThroughPortals
                && PortalConfig.entityTravel
                && PortalConfig.maxDepth > 0
                && !origin.captureBlockSnapshots
                && !origin.restoringBlockSnapshots
                && !world.captureBlockSnapshots
                && !world.restoringBlockSnapshots
                && !entity.isDead
                && entity.worldObj == origin
                && entity.dimension == origin.provider.dimensionId
                && entity.getEntityId() == networkId
                && origin.getEntityByID(networkId) == entity
                && uuid.equals(entity.getUniqueID())
                && createdAt.x() == entity.posX
                && createdAt.y() == entity.posY
                && createdAt.z() == entity.posZ
                && source.tile() == tile
                && (origin.getBlockMetadata(source.x(), source.y(), source.z()) & 7) == side.ordinal()
                && (world.provider.dimensionId != -1 || origin.func_73046_m()
                    .getAllowNether());
        }

        public boolean permits(WorldServer world, Vec3D position) {
            if (!position.isFinite() || !current(world)) return false;
            var origin = source.world();
            var registry = PortalRegistry.get(origin);
            var group = face.group();
            if (registry.find(group.id()) != group || registry.revision(group.id()) > revision
                || !NetherPortals.intact(group)) return false;
            long checked = registry.revision();
            if (checked != revision) {
                var live = crossing(origin, start, end);
                if (live == null || live.face() != face) return false;
            }
            var exit = new Cell(
                world,
                MathHelper.floor_double(position.x()),
                MathHelper.floor_double(position.y()),
                MathHelper.floor_double(position.z()));
            /*
             * Claim callbacks can replace a tile or insert a nearer opening before the launch commits.
             */
            return exit.loaded() && !source.equals(exit)
                && source.permits(exit)
                && current(world)
                && exit.loaded()
                && registry.revision() == checked
                && registry.find(group.id()) == group
                && registry.revision(group.id()) <= revision;
        }
    }

    public static ItemStack dispense(IBlockSource block, ItemStack stack, Supplier<ItemStack> nativeAction) {
        var previous = ACTIVE.get();
        var current = begin(block, stack);
        if (previous == null && current == null) return nativeAction.get();
        ACTIVE.set(current);
        try {
            ItemStack remaining;
            try {
                remaining = nativeAction.get();
            } finally {
                if (previous == null) ACTIVE.remove();
                else ACTIVE.set(previous);
            }
            if (current != null && current.created != null && !current.ambiguous) current.queue();
            return remaining;
        } finally {
            /*
             * Once queued, the launch itself protects this item. A failed launch leaves it available locally.
             */
            if (current != null && current.created != null) PortalPickup.unstage(current.created);
        }
    }

    private static PortalDispense begin(IBlockSource block, ItemStack stack) {
        if (!PortalConfig.useThroughPortals || !PortalConfig.entityTravel
            || PortalConfig.maxDepth < 1
            || !(block.getWorld() instanceof WorldServer world)
            || world.captureBlockSnapshots
            || world.restoringBlockSnapshots
            || stack == null
            || stack.stackSize <= 0) return null;
        int x = block.getXInt(), y = block.getYInt(), z = block.getZInt();
        var area = AxisAlignedBB.getBoundingBox(x - 1, y - 1, z - 1, x + 2, y + 2, z + 2);
        if (!PortalTravel.nearOpening(world, area)) return null;
        var source = new Cell(world, x, y, z);
        var side = ForgeDirection.getOrientation(block.getBlockMetadata() & 7);
        if (side == ForgeDirection.UNKNOWN || !(source.tile() instanceof TileEntityDispenser tile)
            || tile != block.getBlockTileEntity()) return null;
        return new PortalDispense(source, tile, side, stack.getItem());
    }

    public static void joined(Entity entity) {
        var shot = ACTIVE.get();
        if (shot == null || entity.worldObj != shot.source.world() || PortalPickup.blocked(entity)) return;
        if (entity instanceof EntityItem item) {
            var stack = item.getDataWatcher()
                .getWatchableObjectItemStack(10);
            if (stack == null || stack.getItem() != shot.input) return;
        } else if (!(entity instanceof EntityTNTPrimed) && !PortalProjectiles.flight(entity)) return;
        var delta = new Vec3D(entity.posX, entity.posY, entity.posZ).sub(shot.center);
        var dir = shot.side;
        double along = delta.x() * dir.offsetX + delta.y() * dir.offsetY + delta.z() * dir.offsetZ;
        if (!(along >= .35 && along <= 1.05) || delta.lengthSquared() - along * along > .125) return;
        if (shot.created != null) {
            if (shot.created != entity) shot.ambiguous = true;
            return;
        }
        shot.created = entity;
        PortalPickup.stage(entity);
        shot.createdAt = new Vec3D(entity.posX, entity.posY, entity.posZ);
        shot.createdId = entity.getUniqueID();
        shot.networkId = entity.getEntityId();
    }

    private static Crossing crossing(WorldServer world, Vec3D center, Vec3D end) {
        var registry = PortalRegistry.get(world);
        PortalFace first = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (var face : registry.nearby(world.provider.dimensionId, center, 1.5)) {
            double at = face.portal()
                .crossingFraction(center, end, 0);
            if (!Double.isFinite(at)) continue;
            if (at < nearest - 1e-7) {
                nearest = at;
                first = face;
            } else if (Math.abs(at - nearest) <= 1e-7) first = null;
        }
        return first == null ? null : new Crossing(first, nearest);
    }

    private void queue() {
        var world = source.world();
        if (createdId == null || created.isDead
            || created.worldObj != world
            || world.getEntityByID(networkId) != created) return;
        var point = createdAt;
        var end = created instanceof EntityItem && side == ForgeDirection.UP ? point.with(1, created.boundingBox.maxY)
            : point;
        var crossing = crossing(world, center, end);
        if (crossing == null) return;
        var first = crossing.face();
        double nearest = crossing.fraction();
        var portal = first.portal();
        if (!portal.hasFlag(ACCESS) || portal.hasFlag(PortalFlags.MIRROR)
            || portal.hasFlag(PortalFlags.CLOSING)
            || portal.hasFlag(PortalFlags.PLAYER_SPECIFIC)) return;
        var hit = center.lerp(end, nearest);
        boolean body = !PortalProjectiles.flight(created);
        if (body && portal.shape() instanceof FramelessShape shape
            && shape.mounted()
            && !PortalContact.fitsEntry(created, portal, hit)) return;
        var target = DimensionManager.getWorld(Integer.parseInt(portal.targetDimension()));
        var launch = new Launch(
            source,
            tile,
            side,
            center,
            end,
            target,
            first,
            revision,
            created,
            networkId,
            createdId,
            createdAt);
        if (!launch.permits(
            target,
            portal.warp()
                .applyPoint(point)))
            return;
        PortalTravel.launch(created, launch, new PortalContact(nearest, point, body, hit));
    }
}
