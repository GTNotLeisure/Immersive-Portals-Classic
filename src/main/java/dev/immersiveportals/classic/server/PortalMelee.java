package dev.immersiveportals.classic.server;

import java.util.IdentityHashMap;
import java.util.Map;

import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.world.WorldServer;

import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.net.SceneMessage.Actor;
import dev.immersiveportals.classic.net.SceneMessage.Living;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.travel.EntityArrivalMessage;
import dev.immersiveportals.classic.travel.PortalRelations;

public class PortalMelee {

    private Map<EntityLiving, Actor> older = new IdentityHashMap<>();
    private Map<EntityLiving, Actor> latest = new IdentityHashMap<>();
    private final Map<EntityLiving, Steps> steps = new IdentityHashMap<>(4);

    private static class Steps {

        private final Vec3D[] starts = new Vec3D[Viewer.ACTOR_INTERVAL];
        private Vec3D bridge;
        private int bridgeTick;
        private int size;
        private int tick;
        private Vec3D end;
        private EntityLiving passenger;
        private int seated;

        private void add(EntityLiving mob, Vec3D start, Actor actor, int now) {
            var next = new Vec3D(actor.x(), actor.y(), actor.z());
            if (tick + 1 != now || end == null || start.distanceSquaredTo(end) > 1e-6) {
                size = 0;
                bridge = null;
                if (end != null && now - tick > 0
                    && now - tick < Viewer.ACTOR_INTERVAL
                    && start.distanceSquaredTo(end) > 1e-6
                    && EntityArrivalMessage.joins(end, start, next)) {
                    bridge = end;
                    bridgeTick = tick;
                }
            }
            if (size == 0 || passenger != mob.riddenByEntity) {
                passenger = mob.riddenByEntity instanceof EntityLiving rider ? rider : null;
                seated = 0;
            }
            if (size == starts.length) {
                bridge = null;
                size--;
            }
            System.arraycopy(starts, 0, starts, 1, size);
            size++;
            if (passenger != null) seated = Math.min(size, seated + 1);
            starts[0] = start;
            end = next;
            tick = now;
        }

        private Vec3D start(int index, int now) {
            /*
             * Only the oldest segment can bridge a gap. Its actual start survives expiry of the earlier endpoint.
             */
            if (index == size - 1 && bridge != null && now - bridgeTick < Viewer.ACTOR_INTERVAL) return bridge;
            return starts[index];
        }

        private int count(Actor last, int now) {
            if (end == null || last.x() != end.x() || last.y() != end.y() || last.z() != end.z()) return 0;
            return Math.max(0, Math.min(size, Viewer.ACTOR_INTERVAL - (now - tick)));
        }
    }

    private int tick;

    public void begin(int now) {
        var reusable = older;
        older = latest;
        latest = reusable;
        latest.clear();
        if (!steps.isEmpty()) steps.values()
            .removeIf(path -> now - path.tick >= Viewer.ACTOR_INTERVAL);
        if (now - tick != Viewer.ACTOR_INTERVAL) older.clear();
        tick = now;
    }

    public void sent(EntityLiving mob, Actor actor) {
        var previous = latest.put(mob, actor);
        if (previous == null) previous = older.get(mob);
        if (previous != null && previous.pose() instanceof Living before
            && actor.pose() instanceof Living after
            && (before.vehicle() != after.vehicle() || before.holder() != after.holder())) {
            /*
             * A new seat or leash can move the mob discontinuously within a scene interval.
             */
            older.remove(mob);
            steps.remove(mob);
        }
    }

    /**
     * Retain the same measured segment the observer received, including externally pushed mobs.
     */
    public void moved(EntityLiving mob, Actor actor, Vec3D start, int now) {
        if (now - tick > Viewer.ACTOR_INTERVAL) {
            clear();
            tick = now;
        }
        sent(mob, actor);
        steps.computeIfAbsent(mob, ignored -> new Steps())
            .add(mob, start, actor, now);
    }

    /**
     * Arrival starts a new interpolation interval for this actor without discarding other visible mobs.
     */
    public void arrived(EntityLiving mob, Actor actor) {
        steps.remove(mob);
        older.remove(mob);
        latest.put(mob, actor);
    }

    public void forget(Actor actor) {
        latest.entrySet()
            .removeIf(entry -> {
                var sample = entry.getValue();
                if (sample.id() != actor.id() || sample.dimension() != actor.dimension()) return false;
                older.remove(entry.getKey());
                steps.remove(entry.getKey());
                return true;
            });
    }

    public void clear() {
        older.clear();
        latest.clear();
        steps.clear();
    }

    /**
     * The server chooses from its own samples. The client's entity ID can only reject that choice later.
     */
    public MovingObjectPosition pick(EntityPlayerMP player, WorldServer world, PortalRay ray, Iterable<?> candidates,
        MovingObjectPosition block, PortalRegistry registry) {
        int now = world.func_73046_m()
            .getTickCounter();
        if (PortalRay.cut(block) || ray.entities() <= 0.0001 || now - tick > Viewer.ACTOR_INTERVAL) return block;
        var from = PortalRay.vector(ray.start());
        var to = PortalRay.vector(ray.end());
        double limit = block == null ? ray.entities() : Math.min(ray.entities(), from.distanceTo(block.hitVec));
        MovingObjectPosition best = block;
        for (var candidate : candidates) {
            if (!(candidate instanceof EntityLiving mob) || !mob.isEntityAlive()
                || mob.isInvisible()
                || !mob.canBeCollidedWith()
                || mob == player.ridingEntity && !mob.canRiderInteract()
                || mob.worldObj != world
                || world.getEntityByID(mob.getEntityId()) != mob) continue;
            var end = latest.get(mob);
            if (end == null || end.dimension() != ray.dimension()) continue;
            var start = older.get(mob);
            var position = new Vec3D(mob.posX, mob.posY, mob.posZ);
            var last = new Vec3D(end.x(), end.y(), end.z());
            var path = mob.ridingEntity == null ? steps.get(mob) : null;
            int count = path == null ? 0 : path.count(end, now);
            Vec3D offset = null;
            /*
             * Use only consecutive steps sent to this viewer while the same rider occupied the seat.
             */
            if (mob.ridingEntity instanceof EntityLiving mount && end.pose() instanceof Living pose
                && pose.vehicle() == mount.getEntityId()
                && pose.holder() < 0) {
                var shared = steps.get(mount);
                var root = latest.get(mount);
                if (shared != null && shared.passenger == mob
                    && root != null
                    && root.dimension() == ray.dimension()
                    && PortalRelations.motionPassenger(mount) == mob) {
                    int available = shared.count(root, now);
                    if (available > 0) {
                        path = shared;
                        count = Math.min(available, shared.seated);
                        offset = position.add(-mount.posX, -mount.posY, -mount.posZ);
                        last = shared.end.add(offset);
                    }
                }
            }
            if (last.distanceSquaredTo(position) > 1) continue;
            double border = mob.getCollisionBorderSize();
            var box = mob.boundingBox.expand(border, border, border);
            boolean accepted = false;
            for (int i = 0; i < Math.max(count, 1) && !accepted; i++) {
                var first = offset != null ? path.starts[i].add(offset)
                    : count > 0 ? path.start(i, now)
                        : start == null || start.dimension() != end.dimension() ? last
                            : new Vec3D(start.x(), start.y(), start.z());
                if (first.distanceSquaredTo(last) > 1) break;
                int divisions = first.equals(last) ? 0 : Viewer.ACTOR_INTERVAL;
                for (int step = divisions; step >= 0; --step) {
                    var sample = divisions == 0 ? last : first.lerp(last, (double) step / divisions);
                    var delta = sample.sub(position);
                    if (delta.lengthSquared() > 1) continue;
                    var past = box.getOffsetBoundingBox(delta.x(), delta.y(), delta.z());
                    var hit = past.calculateIntercept(from, to);
                    var point = past.isVecInside(from) ? from : hit == null ? null : hit.hitVec;
                    if (point == null || point.distanceTo(from) >= limit) continue;
                    accepted = true;
                    if (!visibleNow(player, world, ray, registry, mob)) break;
                    best = new MovingObjectPosition(mob, point);
                    limit = point.distanceTo(from);
                    break;
                }
                last = first;
            }
        }
        return best;
    }

    /**
     * Reject a moved mob if a wall, another actor, a portal or the original range now separates it from the exit.
     */
    private static boolean visibleNow(EntityPlayerMP player, WorldServer world, PortalRay ray, PortalRegistry registry,
        EntityLiving mob) {
        var box = mob.boundingBox;
        var center = new Vec3D((box.minX + box.maxX) / 2, (box.minY + box.maxY) / 2, (box.minZ + box.maxZ) / 2);
        var direction = center.sub(ray.start());
        if (direction.dot(
            ray.end()
                .sub(ray.start()))
            <= 0) return false;
        // The mob may have moved behind the exit since the last streamed sample. Use the tangent at the actual hit.
        var portal = ray.face()
            .portal();
        var inward = portal.warp()
            .applyDirection(portal.normalAt(ray.entrance()));
        if (direction.dot(inward) >= 0) return false;
        var end = ray.start()
            .addScaled(direction.normalized(), ray.entities());
        var current = new PortalRay(
            ray.face(),
            ray.entrance(),
            ray.start(),
            end,
            ray.entities(),
            ray.entities(),
            ray.parent());
        if (!PortalInteraction.loaded(world, current)) return false;
        var block = current.traceBlocks(world, false, player);
        var hit = current.pick(player, PortalRay.candidates(world, player, current.start(), end), block);
        return hit != null && hit.entityHit == mob
            && current.next(player, registry.nearby(ray.dimension(), ray.start(), 16), hit) == null;
    }
}
