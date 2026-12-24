package dev.immersiveportals.classic.server;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.command.IEntitySelector;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayer;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.geom.ApertureProjection;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Plane3D;
import dev.immersiveportals.classic.core.math.TransformedBox;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.travel.NetherPortals;
import dev.immersiveportals.classic.travel.PortalTravel;

public class PortalRange {

    public record Hit(Entity entity, WorldServer target, Warp projection, double distanceSquared) {}

    private record View(View parent, PortalFace entrance, WorldServer world, Vec3D origin, Warp forward,
        TransformedBox scan, Box3D bounds, List<PortalFace> faces, Plane3D[] planes) {

        private static boolean returnsImmediately(PortalFace entrance, PortalFace face) {
            return entrance != null && face.group() == entrance.group()
                && reverse(face.role()) != reverse(entrance.role());
        }

        private static boolean reverse(GroupRole role) {
            return role == GroupRole.REVERSE || role == GroupRole.REVERSE_BACKFACE;
        }

        private static double margin(Plane3D plane, double x, double y, double z) {
            var axis = plane.normal();
            var point = plane.point();
            return axis.x() * (x - point.x()) + axis.y() * (y - point.y()) + axis.z() * (z - point.z()) + EPSILON;
        }

        private boolean outside(Box3D box) {
            if (planes == null) return false;
            for (var plane : planes) {
                var axis = plane.normal();
                double x = axis.x() >= 0 ? box.maxX() : box.minX();
                double y = axis.y() >= 0 ? box.maxY() : box.minY();
                double z = axis.z() >= 0 ? box.maxZ() : box.minZ();
                if (margin(plane, x, y, z) < 0) return true;
            }
            return false;
        }

        /*
         * A narrow portal can expose only the interior. Confirm the clipped center with a full ray.
         */
        private Vec3D clippedCenter(Box3D box) {
            if (planes == null) return null;
            double x0 = box.minX(), y0 = box.minY(), z0 = box.minZ();
            double x1 = box.maxX(), y1 = box.maxY(), z1 = box.maxZ();
            boolean changed = false;
            for (var plane : planes) {
                var axis = plane.normal();
                double nx = axis.x(), ny = axis.y(), nz = axis.z();
                double room = margin(plane, nx >= 0 ? x1 : x0, ny >= 0 ? y1 : y0, nz >= 0 ? z1 : z0);
                if (room < 0) return null;
                if (Math.abs(nx) * (x1 - x0) > room) {
                    if (nx > 0) x0 = x1 - room / nx;
                    else x1 = x0 - room / nx;
                    changed = true;
                }
                if (Math.abs(ny) * (y1 - y0) > room) {
                    if (ny > 0) y0 = y1 - room / ny;
                    else y1 = y0 - room / ny;
                    changed = true;
                }
                if (Math.abs(nz) * (z1 - z0) > room) {
                    if (nz > 0) z0 = z1 - room / nz;
                    else z1 = z0 - room / nz;
                    changed = true;
                }
            }
            if (!changed || x0 >= x1 || y0 >= y1 || z0 >= z1) return null;
            return new Vec3D((x0 + x1) * .5, (y0 + y1) * .5, (z0 + z1) * .5);
        }
    }

    private record Candidate(Hit hit, View view, Vec3D position, Box3D body, Vec3D point, Candidate parent) {}

    private static final double EPSILON = 1e-7;
    private static final int ACCESS = PortalFlags.VISIBLE | PortalFlags.INTERACTABLE;
    private static final Set<Class<?>> WARNED = ConcurrentHashMap.newKeySet();
    private static final ThreadLocal<Boolean> SEARCHING = new ThreadLocal<>();
    private static final Comparator<Candidate> NEAREST = Comparator.comparingDouble(
        (Candidate entry) -> entry.hit()
            .distanceSquared())
        .thenComparingInt(
            entry -> entry.hit()
                .entity()
                .getEntityId());

    private final WorldServer source;
    private final Vec3D center;
    private final Box3D area;
    private final double radius;
    private final Class<?> type;
    private final Entity excluded;
    private final Entity viewer;
    private final Vec3D viewerPosition;
    private final UUID owner;
    private final PortalRegistry registry;
    private final long revision;
    private final long worlds;
    private final int depth;
    private final List<?> local;
    private IdentityHashMap<Object, Boolean> included;
    private ApertureProjection aperture;
    private final IdentityHashMap<Entity, Candidate> nearest = new IdentityHashMap<>(4);

    private PortalRange(WorldServer source, Vec3D center, Box3D area, Class<?> type, Entity excluded, List<?> local,
        Entity viewer, PortalRegistry registry) {
        this.source = source;
        this.center = center;
        this.area = area;
        this.radius = area.halfExtents()
            .length() + center.distanceTo(area.center());
        this.type = type;
        this.excluded = excluded;
        this.viewer = viewer;
        this.viewerPosition = viewer == null ? null : new Vec3D(viewer.posX, viewer.posY, viewer.posZ);
        this.owner = viewer instanceof EntityPlayerMP && !(viewer instanceof FakePlayer) ? viewer.getUniqueID() : null;
        this.registry = registry;
        revision = registry.revision();
        worlds = PortalStreaming.tickets()
            .worldRevision();
        depth = PortalConfig.maxDepth;
        this.local = local;
    }

    public static List<Hit> find(WorldServer source, Vec3D center, AxisAlignedBB area, Class<?> type, Entity excluded,
        List<?> local, IEntitySelector selector, Entity viewer) {
        if (!PortalConfig.centeredEntityQueries || !PortalConfig.useThroughPortals
            || PortalConfig.maxDepth <= 0
            || center == null
            || !center.isFinite()
            || area == null
            || SEARCHING.get() != null) return List.of();
        SEARCHING.set(true);
        try {
            var box = bounds(area);
            if (box.isEmpty() || !box.contains(center)
                || !box.halfExtents()
                    .isFinite()
                || !active(source)) return List.of();
            var registry = PortalRegistry.get(source);
            var faces = registry.facesIn(source.provider.dimensionId, box);
            if (faces.isEmpty() || !resident(source, center)) return List.of();
            var query = new PortalRange(source, center, box, type, excluded, local, viewer, registry);
            if (!query.current()) return List.of();
            query.visit(new View(null, null, source, center, Warp.IDENTITY, null, box, faces, null), 0);
            return query.select(selector);
        } catch (RuntimeException | LinkageError failure) {
            if (WARNED.add(failure.getClass()))
                ImmersivePortals.LOG.warn("Skipping unavailable portal range results", failure);
            return List.of();
        } finally {
            SEARCHING.remove();
        }
    }

    private static Box3D bounds(AxisAlignedBB box) {
        return new Box3D(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
    }

    private static boolean active(WorldServer world) {
        return PortalTravel.active(world) && (world.provider.dimensionId != -1 || world.func_73046_m()
            .getAllowNether());
    }

    private boolean current() {
        return PortalConfig.centeredEntityQueries && PortalConfig.useThroughPortals
            && depth <= PortalConfig.maxDepth
            && registry.revision() == revision
            && PortalStreaming.tickets()
                .worldRevision() == worlds
            && (viewer == null || !viewer.isDead && viewer.worldObj == source
                && viewer.dimension == source.provider.dimensionId
                && viewer.posX == viewerPosition.x()
                && viewer.posY == viewerPosition.y()
                && viewer.posZ == viewerPosition.z()
                && (owner == null
                    || owner.equals(viewer.getUniqueID()) && source.getEntityByID(viewer.getEntityId()) == viewer));
    }

    private boolean visible(PortalFace face) {
        return face.portal()
            .hasFlag(PortalFlags.VISIBLE)
            && face.group()
                .visibleTo(owner);
    }

    private boolean passable(PortalFace face) {
        var portal = face.portal();
        return portal.hasFlag(ACCESS) && !portal.hasFlag(PortalFlags.MIRROR)
            && !portal.hasFlag(PortalFlags.CLOSING)
            && face.group()
                .visibleTo(owner)
            && registry.current(face);
    }

    private boolean approaches(PortalFace previous, PortalFace face, Vec3D origin) {
        var portal = face.portal();
        boolean front = portal.shape() instanceof CylinderShape cylinder ? cylinder.faces(
            portal.frame()
                .toLocal(origin),
            EPSILON) : portal.isInFront(origin) && !View.returnsImmediately(previous, face);
        return front && passable(face);
    }

    private boolean continuation(PortalFace previous, List<PortalFace> faces, Vec3D origin) {
        for (var face : faces) if (approaches(previous, face, origin)) return true;
        return false;
    }

    private void visit(View view, int level) {
        for (var face : view.faces()) {
            var portal = face.portal();
            if (view.outside(portal.bounds()) || !approaches(view.entrance(), face, view.origin())) continue;
            var target = PortalStreaming.tickets()
                .liveWorld(Integer.parseInt(portal.targetDimension()));
            if (target == null) continue;
            boolean populated = !population(target).isEmpty();
            if (!populated && (level + 1 == depth || !registry.hasFaces(target.provider.dimensionId))) continue;
            var region = beyond(view, portal.bounds());
            if (region == null) continue;
            var forward = view.forward()
                .then(portal.warp());
            var scan = populated ? new TransformedBox(area, forward) : null;
            var extent = populated ? scan.bounds() : forward.applyBox(area);
            var box = extent.intersection(
                portal.warp()
                    .applyBox(region));
            if (box == null) continue;
            var origin = forward.applyPoint(center);
            var faces = registry.facesIn(target.provider.dimensionId, box);
            /*
             * An empty world may still have an onward route beyond the reverse face.
             */
            if (!populated && !continuation(face, faces, origin)) continue;
            if (!active(target) || !NetherPortals.intact(face.group())) continue;
            var next = new View(view, face, target, origin, forward, scan, box, faces, frustum(portal, view, origin));
            if (populated) collect(next);
            if (level + 1 < depth && !next.faces()
                .isEmpty()) visit(next, level + 1);
            if (!current()) return;
        }
    }

    /*
     * Planar edges bound a perspective cone. Curved walls use the conservative sweep.
     */
    private static Plane3D[] frustum(PortalSnapshot portal, View parent, Vec3D target) {
        var inherited = parent.planes();
        int first = portal.curved() ? 0 : 5;
        if (first == 0 && inherited == null) return null;
        var planes = new Plane3D[first + (inherited == null ? 0 : inherited.length)];
        var warp = portal.warp();
        if (inherited != null) {
            for (int i = 0; i < inherited.length; i++) planes[first + i] = warp.applyPlane(inherited[i]);
        }
        if (first == 0) return planes;
        var frame = portal.frame();
        var eye = frame.toLocal(parent.origin());
        var aperture = portal.shape()
            .bounds();
        var axis = warp.applyDirection(
            portal.plane()
                .normal())
            .negate();
        var u = warp.applyDirection(frame.axisU())
            .mul(eye.z());
        var v = warp.applyDirection(frame.axisV())
            .mul(eye.z());
        planes[0] = new Plane3D(portal.exitOrigin(), axis);
        planes[1] = new Plane3D(
            target,
            u.addScaled(axis, eye.x() - aperture.minU())
                .normalized());
        planes[2] = new Plane3D(
            target,
            u.negate()
                .addScaled(axis, aperture.maxU() - eye.x())
                .normalized());
        planes[3] = new Plane3D(
            target,
            v.addScaled(axis, eye.y() - aperture.minV())
                .normalized());
        planes[4] = new Plane3D(
            target,
            v.negate()
                .addScaled(axis, aperture.maxV() - eye.y())
                .normalized());
        return planes;
    }

    /*
     * Bound the rays beyond the opening before scanning columns or following the next gate.
     */
    private Box3D beyond(View view, Box3D aperture) {
        var gate = view.bounds()
            .intersection(aperture.inflate(EPSILON));
        if (gate == null) return null;
        var origin = view.origin();
        double near = origin.distanceTo(closest(gate, origin));
        if (near < EPSILON) return view.bounds();
        double scale = Math.max(
            1,
            radius * view.forward()
                .scale() / near);
        var far = Box3D.of(origin.lerp(gate.corner(0), scale), origin.lerp(gate.corner(7), scale));
        return view.bounds()
            .intersection(gate.union(far));
    }

    private static Vec3D closest(Box3D box, Vec3D point) {
        return new Vec3D(
            Math.max(box.minX(), Math.min(point.x(), box.maxX())),
            Math.max(box.minY(), Math.min(point.y(), box.maxY())),
            Math.max(box.minZ(), Math.min(point.z(), box.maxZ())));
    }

    private List<?> population(WorldServer world) {
        return type != null && EntityPlayer.class.isAssignableFrom(type) ? world.playerEntities
            : world.loadedEntityList;
    }

    private void collect(View view) {
        var world = view.world();
        var entities = population(world);
        if (entities.isEmpty()) return;
        if (entities == world.playerEntities) {
            collect(view, entities);
            return;
        }
        var box = view.bounds();
        double margin = World.MAX_ENTITY_RADIUS;
        int x0 = column(box.minX() - margin), z0 = column(box.minZ() - margin);
        int x1 = column(box.maxX() + margin), z1 = column(box.maxZ() + margin);
        /*
         * Large scaled projections can include millions of empty columns. Bound work by the resident population.
         */
        if ((long) (x1 - x0 + 1) * (z1 - z0 + 1) * 8 >= entities.size()) {
            collect(view, entities);
            return;
        }
        int first = Math.max(0, column(box.minY() - margin));
        int last = column(box.maxY() + margin);
        for (int x = x0; x <= x1; x++) {
            for (int z = z0; z <= z1; z++) {
                var chunk = Cell.loadedColumn(world, x, z);
                if (chunk == null || chunk.entityLists.length == 0) continue;
                var sections = chunk.entityLists;
                int end = MathHelper.clamp_int(last, 0, sections.length - 1);
                for (int y = Math.min(first, sections.length - 1); y <= end; y++) collect(view, sections[y]);
            }
        }
    }

    private static int column(double coordinate) {
        return (int) Math.floor(coordinate) >> 4;
    }

    private void collect(View view, List<?> entities) {
        for (int i = 0; i < entities.size(); i++) {
            if (entities.get(i) instanceof Entity entity && entity.addedToChunk
                && (type == null || type.isInstance(entity))) consider(view, entity, null, nearest);
        }
    }

    private boolean included(Entity entity) {
        if (local == null || local.isEmpty()) return false;
        if (local.size() <= 8) {
            for (var entry : local) if (entry == entity) return true;
            return false;
        }
        if (included == null) {
            included = new IdentityHashMap<>(local.size());
            for (var entry : local) included.put(entry, true);
        }
        return included.containsKey(entity);
    }

    private void consider(View view, Entity entity, Candidate parent, IdentityHashMap<Entity, Candidate> results) {
        if (entity == null || entity == excluded
            || entity.isDead
            || entity.worldObj != view.world()
            || entity.dimension != view.world().provider.dimensionId
            || entity.boundingBox == null) return;
        var box = entity.boundingBox;
        var clip = view.bounds();
        if (box.maxX <= clip.minX() || box.minX >= clip.maxX()
            || box.maxY <= clip.minY()
            || box.minY >= clip.maxY()
            || box.maxZ <= clip.minZ()
            || box.minZ >= clip.maxZ()) return;
        var body = bounds(box);
        if (view.outside(body)) return;
        var projected = view.scan()
            .project(body);
        if (projected == null || !body.center()
            .isFinite()) return;
        var position = new Vec3D(entity.posX, entity.posY, entity.posZ);
        var projection = view.scan()
            .inverse();
        double distance = center.distanceSquaredTo(projection.applyPoint(position));
        var other = results.get(entity);
        if (!Double.isFinite(distance) || other != null && other.hit()
            .distanceSquared() <= distance) return;
        var point = witness(view, body, projected);
        if (point == null || included(entity) || !eligible(view.world(), entity, position)) return;
        results.put(
            entity,
            new Candidate(new Hit(entity, view.world(), projection, distance), view, position, body, point, parent));
    }

    private Vec3D witness(View view, Box3D body, Box3D projected) {
        var midpoint = body.center();
        var point = view.scan()
            .inverse()
            .applyPoint(midpoint);
        if (view.bounds()
            .contains(midpoint) && area.contains(point)
            && reaches(view, point)) return point;
        var overlap = view.bounds()
            .intersection(body);
        if (overlap == null) return null;
        var middle = midpoint;
        if (!overlap.equals(body)) {
            middle = overlap.center();
            point = view.scan()
                .inverse()
                .applyPoint(middle);
            if (area.contains(point) && reaches(view, point)) return point;
        }
        var common = area.intersection(projected);
        if (common == null) return null;
        if (!common.equals(projected)) {
            point = common.center();
            if (overlap.contains(
                view.forward()
                    .applyPoint(point))
                && reaches(view, point)) return point;
        }
        var clipped = view.clippedCenter(overlap);
        if (clipped != null) {
            point = view.scan()
                .inverse()
                .applyPoint(clipped);
            if (area.contains(point) && reaches(view, point)) return point;
        }
        for (int i = 0; i < 8; i++) {
            point = view.scan()
                .inverse()
                .applyPoint(
                    overlap.corner(i)
                        .lerp(middle, EPSILON));
            if (area.contains(point) && reaches(view, point)) return point;
        }
        /*
         * The center can lie in a hole while every corner misses the rim.
         */
        for (var leg = view; leg.entrance() != null; leg = leg.parent()) {
            var portal = leg.entrance()
                .portal();
            if (aperture == null) aperture = new ApertureProjection(center, area);
            var parent = leg.parent();
            var toSource = parent.entrance() == null ? Warp.IDENTITY
                : parent.forward()
                    .inverse();
            point = aperture.witness(
                portal.frame(),
                portal.shape(),
                toSource,
                view.forward(),
                overlap,
                candidate -> overlap.contains(
                    view.forward()
                        .applyPoint(candidate))
                    && reaches(view, candidate));
            if (point != null) return point;
        }
        return null;
    }

    private boolean reaches(View view, Vec3D point) {
        var start = enter(view, point);
        return start != null && clear(
            view,
            start,
            view.forward()
                .applyPoint(point),
            null,
            1);
    }

    /*
     * Replay the ray to verify face order, aperture holes and approach direction.
     */
    private Vec3D enter(View view, Vec3D point) {
        var parent = view.parent();
        if (parent == null) return center;
        var start = enter(parent, point);
        if (start == null) return null;
        var portal = view.entrance()
            .portal();
        var end = parent.forward()
            .applyPoint(point);
        double t = portal.crossingFraction(start, end, 0);
        if (!(t > 0 && t < 1) || !clear(parent, start, end, view.entrance(), t)) return null;
        var entry = start.lerp(end, t);
        var exit = portal.warp()
            .applyPoint(entry);
        var normal = portal.normalAt(entry);
        if (!permitted(parent.world(), entry.addScaled(normal, EPSILON)) || !permitted(
            view.world(),
            exit.addScaled(
                portal.warp()
                    .applyDirection(normal),
                -EPSILON)))
            return null;
        var destination = view.forward()
            .applyPoint(point);
        return exit.lerp(destination, Math.min(0.5, EPSILON / exit.distanceTo(destination)));
    }

    /*
     * Compare the original ray fractions and keep the first visible face on exact ties.
     */
    private boolean clear(View view, Vec3D start, Vec3D end, PortalFace expected, double limit) {
        boolean earlier = true;
        for (var face : view.faces()) {
            if (face == expected) {
                earlier = false;
                continue;
            }
            if (!visible(face)) continue;
            double fraction = face.portal()
                .crossingFraction(start, end, 0);
            if (fraction < limit || earlier && fraction == limit) return false;
        }
        return true;
    }

    private static boolean resident(WorldServer world, Vec3D point) {
        return point.isFinite() && Cell.loadedColumn(world, column(point.x()), column(point.z())) != null;
    }

    private boolean permitted(WorldServer world, Vec3D point) {
        return resident(world, point) && Protection.allowLink(
            source,
            MathHelper.floor_double(center.x()),
            MathHelper.floor_double(center.z()),
            world,
            MathHelper.floor_double(point.x()),
            MathHelper.floor_double(point.z()));
    }

    private boolean eligible(WorldServer world, Entity entity, Vec3D position) {
        return world.getEntityByID(entity.getEntityId()) == entity && permitted(world, position)
            && (!(viewer instanceof EntityPlayerMP player) || Protection.allowEntity(player, entity));
    }

    private boolean valid(Candidate candidate) {
        var hit = candidate.hit();
        var entity = hit.entity();
        var position = candidate.position();
        if (!current() || !active(source)
            || !resident(source, center)
            || entity.isDead
            || entity.worldObj != hit.target()
            || entity.dimension != hit.target().provider.dimensionId
            || entity.posX != position.x()
            || entity.posY != position.y()
            || entity.posZ != position.z()
            || entity.boundingBox == null
            || !candidate.body()
                .equals(bounds(entity.boundingBox))
            || (candidate.parent() == null ? !entity.addedToChunk : !valid(candidate.parent()))) return false;
        for (var view = candidate.view(); view.entrance() != null; view = view.parent()) {
            if (!active(view.world()) || !passable(view.entrance())
                || !NetherPortals.intact(
                    view.entrance()
                        .group()))
                return false;
        }
        return eligible(hit.target(), entity, position) && reaches(candidate.view(), candidate.point()) && current();
    }

    /*
     * Selectors can remove entities or close gates. Revalidate after the last callback.
     */
    private List<Hit> select(IEntitySelector selector) {
        if (nearest.isEmpty() || !current()) return List.of();
        var ordered = new ArrayList<>(nearest.values());
        ordered.sort(NEAREST);
        if (selector == null && type != null) return finish(ordered);
        var accepted = new ArrayList<Candidate>(nearest.size());
        var parts = type == null ? new IdentityHashMap<Entity, Candidate>(4) : null;
        for (var candidate : ordered) {
            if (!current()) return List.of();
            var entity = candidate.hit()
                .entity();
            /*
             * The native selector has already seen local entities even if it rejected them.
             */
            if (selector != null && local != null
                && candidate.hit()
                    .target() == source
                && area.intersects(candidate.body())) continue;
            if (!valid(candidate) || selector != null && !selector.isEntityApplicable(entity)) continue;
            accepted.add(candidate);
            if (parts == null || selector != null && !valid(candidate)) continue;
            var children = entity.getParts();
            if (children != null) {
                for (var child : children)
                    if (!nearest.containsKey(child)) consider(candidate.view(), child, candidate, parts);
            }
        }
        if (parts != null && !parts.isEmpty()) {
            for (var part : parts.values()) {
                if (!current()) return List.of();
                if (valid(part) && (selector == null || selector.isEntityApplicable(
                    part.hit()
                        .entity())))
                    accepted.add(part);
            }
            accepted.sort(NEAREST);
        }
        return finish(accepted);
    }

    private List<Hit> finish(List<Candidate> accepted) {
        if (!current() || !active(source)) return List.of();
        var hits = new ArrayList<Hit>(accepted.size());
        for (var candidate : accepted) if (valid(candidate)) hits.add(candidate.hit());
        return current() && PortalRegistry.get(source) == registry ? hits : List.of();
    }
}
