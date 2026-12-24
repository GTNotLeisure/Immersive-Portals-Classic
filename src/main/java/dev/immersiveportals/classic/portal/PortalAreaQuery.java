package dev.immersiveportals.classic.portal;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.command.IEntitySelector;
import net.minecraft.entity.Entity;
import net.minecraft.entity.IProjectile;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.projectile.EntityArrow;
import net.minecraft.entity.projectile.EntityFireball;
import net.minecraft.item.Item;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.util.MathHelper;
import net.minecraft.util.Vec3;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.Explosion;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import com.gtnewhorizon.gtnhlib.util.ServerThreadUtil;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.server.PortalRange;
import dev.immersiveportals.classic.server.PortalRange.Hit;
import dev.immersiveportals.classic.server.PortalStreaming;
import dev.immersiveportals.classic.travel.PortalPickup;
import dev.immersiveportals.classic.travel.PortalTravel;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;

public class PortalAreaQuery {

    private static final Set<Class<?>> WARNED = ConcurrentHashMap.newKeySet();

    private record Projection(WorldServer world, int id, Vec3D position, Vec3D projected) {

        private boolean current(Entity entity) {
            return !entity.isDead && entity.worldObj == world
                && entity.dimension == world.provider.dimensionId
                && entity.getEntityId() == id
                && entity.posX == position.x()
                && entity.posY == position.y()
                && entity.posZ == position.z()
                && world.getEntityByID(id) == entity
                && PortalTravel.active(world);
        }
    }

    private final WorldServer source;
    private final PortalRegistry registry;
    private final long revision;
    private final long worlds;
    private final int tick;
    private final List<Object> combined;
    private final IdentityHashMap<Entity, Projection> projections;

    private PortalAreaQuery(WorldServer source, List<?> local, List<Hit> hits, boolean retainLocal) {
        this.source = source;
        registry = PortalRegistry.get(source);
        revision = registry.revision();
        worlds = PortalStreaming.tickets()
            .worldRevision();
        tick = source.func_73046_m()
            .getTickCounter();
        int size = local.size() + hits.size();
        combined = retainLocal ? new Combined(size, local) : new ArrayList<>(size);
        combined.addAll(local);
        projections = new IdentityHashMap<>(hits.size());
        for (var hit : hits) {
            var entity = hit.entity();
            var point = position(entity);
            combined.add(entity);
            projections.put(
                entity,
                new Projection(
                    hit.target(),
                    entity.getEntityId(),
                    point,
                    hit.projection()
                        .applyPoint(point)));
        }
    }

    public static PortalAreaQuery scan(List<?> local, World world, Object filter, AxisAlignedBB box,
        IEntitySelector selector, Object caller, Object argument, boolean item) {
        return scan(local, world, filter, box, selector, caller, argument, item, null, 0, 0, 0);
    }

    /*
     * Trust the midpoint only when an independent source confirms the center.
     */
    public static PortalAreaQuery scan(List<?> local, World world, Object filter, AxisAlignedBB box,
        IEntitySelector selector, Object caller, Object argument, boolean item, Object declared, double x, double y,
        double z) {
        if (!(world instanceof WorldServer server) || local == null
            || box == null
            || !PortalConfig.centeredEntityQueries
            || !PortalConfig.useThroughPortals
            || PortalConfig.maxDepth <= 0
            || !ServerThreadUtil.isCallingFromMinecraftThread()
            || PortalTravel.processing()
            || PortalPickup.collecting()
            || caller instanceof Explosion
            || projectile(caller)) return null;
        var type = filter instanceof Class<?>kind ? kind : null;
        var excluded = filter instanceof Entity entity ? entity : null;
        if (projectile(excluded) || (item || caller instanceof Item) && type != null
            && (EntityItem.class.isAssignableFrom(type) || EntityXPOrb.class.isAssignableFrom(type)
                || EntityArrow.class.isAssignableFrom(type)))
            return null;
        try {
            return collect(local, server, box, type, excluded, selector, caller, argument, declared, x, y, z);
        } catch (RuntimeException | LinkageError failure) {
            if (WARNED.add(failure.getClass())) ImmersivePortals.LOG
                .warn("Keeping the original entity query after an unavailable range callback", failure);
            return null;
        }
    }

    private static PortalAreaQuery collect(List<?> local, WorldServer server, AxisAlignedBB box, Class<?> type,
        Entity excluded, IEntitySelector selector, Object caller, Object argument, Object declared, double x, double y,
        double z) {
        if (!PortalRegistry.get(server)
            .hasFaces(server.provider.dimensionId)) return null;
        var center = midpoint(box);
        if (!center.isFinite()) return null;
        Entity viewer = null;
        if (matches(server, center, caller)) {
            if (caller instanceof Entity entity) viewer = entity;
        } else if (matches(server, center, argument)) {
            if (argument instanceof Entity entity) viewer = entity;
        } else if (matches(server, center, excluded)) viewer = excluded;
        else if (declared != server || !matches(center, x, y, z)) return null;
        var hits = PortalRange.find(server, center, box, type, excluded, local, selector, viewer);
        return hits.isEmpty() ? null : new PortalAreaQuery(server, local, hits, type == null && selector == null);
    }

    private static boolean projectile(Object owner) {
        return owner instanceof IProjectile || owner instanceof EntityFireball;
    }

    private static Vec3D midpoint(AxisAlignedBB box) {
        return new Vec3D((box.minX + box.maxX) * .5, (box.minY + box.maxY) * .5, (box.minZ + box.maxZ) * .5);
    }

    private static Vec3D position(Entity entity) {
        return new Vec3D(entity.posX, entity.posY, entity.posZ);
    }

    private static boolean matches(WorldServer world, Vec3D center, Object owner) {
        if (owner == null) return false;
        if (owner instanceof ChunkCoordinates point) return matches(center, point.posX, point.posY, point.posZ);
        if (owner instanceof ChunkPosition point)
            return matches(center, point.chunkPosX, point.chunkPosY, point.chunkPosZ);
        if (owner instanceof Vec3 point)
            return center.approxEquals(new Vec3D(point.xCoord, point.yCoord, point.zCoord), 1e-6);
        if (owner instanceof Entity entity)
            return entity.worldObj == world && entity.dimension == world.provider.dimensionId
                && !entity.isDead
                && !projectile(entity)
                && (center.approxEquals(position(entity), 1e-6)
                    || entity.boundingBox != null && center.approxEquals(midpoint(entity.boundingBox), 1e-6));
        var host = owner instanceof TileEntity tile ? tile : Mods.gtMachines() ? controller(owner) : null;
        return host != null && !host.isInvalid()
            && host.getWorldObj() == world
            && matches(center, host.xCoord, host.yCoord, host.zCoord)
            && new Cell(world, host.xCoord, host.yCoord, host.zCoord).tile() == host;
    }

    private static boolean matches(Vec3D center, double x, double y, double z) {
        return center.approxEquals(new Vec3D(x, y, z), 1e-6) || x == Math.rint(x) && y == Math.rint(y)
            && z == Math.rint(z)
            && center.approxEquals(new Vec3D(x + .5, y + .5, z + .5), 1e-6);
    }

    @Optional.Method(modid = Mods.Id.GREG_TECH)
    private static TileEntity controller(Object owner) {
        if (!(owner instanceof IMetaTileEntity machine)) return null;
        var base = machine.getBaseMetaTileEntity();
        return base instanceof TileEntity tile && base.getMetaTileEntity() == machine ? tile : null;
    }

    public static List<?> results(List<?> original, PortalAreaQuery query) {
        return query == null || !query.current() ? original : query.combined;
    }

    /*
     * An unfiltered collision lookup can be handed to an item recipe. Retain the native result on the list
     * itself, never the projection context. Clearing a cached list also releases its original entries.
     */
    private static class Combined extends ArrayList<Object> {

        private static final long serialVersionUID = 1L;
        private transient List<?> local;

        private Combined(int capacity, List<?> local) {
            super(capacity);
            this.local = local;
        }

        @Override
        public void clear() {
            local = null;
            super.clear();
        }
    }

    public static List<?> physical(List<?> results) {
        var local = results instanceof Combined list ? list.local : null;
        return local == null ? results : local;
    }

    private boolean current() {
        return PortalConfig.centeredEntityQueries && PortalConfig.useThroughPortals
            && registry.revision() == revision
            && PortalStreaming.tickets()
                .worldRevision() == worlds
            && PortalTravel.active(source)
            && source.func_73046_m()
                .getTickCounter() == tick;
    }

    /*
     * A query is held only by its caller's local variable. No coordinates or world references on an entity change.
     */
    private Vec3D projected(Object object) {
        if (!(object instanceof Entity entity)) return null;
        var projection = projections.get(entity);
        if (projection == null || !current() || !projection.current(entity)) return null;
        return projection.projected();
    }

    public static int dimension(Object owner, int original, PortalAreaQuery query) {
        return query != null && query.projected(owner) != null ? query.source.provider.dimensionId : original;
    }

    public static double coordinate(Object owner, double original, PortalAreaQuery query, int axis) {
        var point = query == null ? null : query.projected(owner);
        return point == null ? original : point.get(axis);
    }

    public static double distance(double original, Object owner, double x, double y, double z, PortalAreaQuery query,
        boolean squared) {
        var point = query == null ? null : query.projected(owner);
        if (point == null) return original;
        double value = point.distanceSquaredTo(new Vec3D(x, y, z));
        return squared ? value : MathHelper.sqrt_double(value);
    }

    private Vec3D difference(Object from, Object to) {
        if (!(from instanceof Entity first) || !(to instanceof Entity second)) return null;
        var a = projected(first);
        var b = projected(second);
        if (a == null && b == null || a == null && first.worldObj != source || b == null && second.worldObj != source)
            return null;
        return (a == null ? position(first) : a).sub(b == null ? position(second) : b);
    }

    public static double distanceSquared(Object from, Object to, double original, PortalAreaQuery query) {
        var delta = query == null ? null : query.difference(from, to);
        return delta == null ? original : delta.lengthSquared();
    }

    public static float distanceTo(Object from, Object to, float original, PortalAreaQuery query) {
        var delta = query == null ? null : query.difference(from, to);
        if (delta == null) return original;
        float x = (float) delta.x(), y = (float) delta.y(), z = (float) delta.z();
        return MathHelper.sqrt_float(x * x + y * y + z * z);
    }
}
