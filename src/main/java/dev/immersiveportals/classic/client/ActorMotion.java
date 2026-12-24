package dev.immersiveportals.classic.client;

import java.lang.ref.WeakReference;
import java.util.IdentityHashMap;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;

import org.lwjgl.opengl.GL11;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.LookAngles;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;
import dev.immersiveportals.classic.net.SceneMessage.Actor;
import dev.immersiveportals.classic.net.SceneMessage.Drop;
import dev.immersiveportals.classic.net.SceneMessage.Living;
import dev.immersiveportals.classic.net.SceneMessage.Orb;
import dev.immersiveportals.classic.travel.EntityArrivalMessage;
import dev.immersiveportals.classic.travel.GravityTransition;
import dev.immersiveportals.classic.travel.PortalRelations;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

public class ActorMotion {

    private static final int HOLD = 2;
    private static final int RELEASE = 6;
    private static final int LIMIT = 256;
    private static final int STOP_HOLD = 64;
    private static final int MAX_BUFFER = 4;
    private static final double STEP_EPSILON_SQUARED = 1.0e-6;
    private static final double WALK_SQUARED = EntityArrivalMessage.MAX_WALK_STEP * EntityArrivalMessage.MAX_WALK_STEP;
    private static final double TRACKER_EPSILON = 5.0 / 32;
    private static final Map<Entity, Long> RETIRED = new IdentityHashMap<>();
    private static final Map<Entity, Vec3D> DISPLAYED = new IdentityHashMap<>();
    private static final Long2ObjectOpenHashMap<Track> TRACKS = new Long2ObjectOpenHashMap<>();
    private static final double WALK_PERIOD = 2 * Math.PI / 0.6662F;
    private static long tick;

    private ActorMotion() {}

    private record Step(Vec3D start, Vec3D end, float head, float body, float yaw, float pitch, float limbSwing,
        float amount, float previousAmount, float weight, double begin, double finish) {

        private boolean stopped() {
            return start.equals(end);
        }

        private Step resume(double now) {
            return new Step(end, end, head, body, yaw, pitch, limbSwing, 0, 0, weight, now - 1, now);
        }

        private Step retime(double from, double factor) {
            return new Step(
                start,
                end,
                head,
                body,
                yaw,
                pitch,
                limbSwing,
                amount,
                previousAmount,
                weight,
                from + (begin - from) * factor,
                from + (finish - from) * factor);
        }

        private Step through(Warp warp, Vec3D basis) {
            var look = LookAngles.throughWarp(warp, yaw, pitch);
            float facing = (float) LookAngles.yawOf(warp.applyDirection(LookAngles.direction(head, pitch)), look[0]);
            float torso = (float) LookAngles.yawOf(warp.applyDirection(LookAngles.direction(body, 0)), look[0]);
            return new Step(
                warp.applyPoint(start)
                    .add(basis),
                warp.applyPoint(end)
                    .add(basis),
                facing,
                torso,
                (float) look[0],
                (float) look[1],
                limbSwing,
                amount,
                previousAmount,
                weight,
                begin,
                finish);
        }
    }

    private record Recovery(Quat turn, double scale, float head, float yaw, float pitch, double start) {

        private double remaining(double now) {
            double t = Math.max(0, Math.min(1, (now - start) / GravityTransition.DURATION));
            return 1 - t * t * (3 - 2 * t);
        }

        private Quat rotation(double remaining) {
            return Quat.slerp(Quat.IDENTITY, turn, remaining);
        }

        private double size(double remaining) {
            return 1 + (scale - 1) * remaining;
        }

        private Recovery retime(double from, double factor) {
            return start <= from ? this : new Recovery(turn, scale, head, yaw, pitch, from + (start - from) * factor);
        }

        private static Recovery carry(Recovery previous, Warp warp, Step from, Step to, Actor actor) {
            if (warp.mirrored()) return null;
            double start = from == null ? to.begin : from.finish;
            double remaining = previous == null ? 0 : previous.remaining(start);
            var prior = remaining > 0 ? previous.rotation(remaining) : Quat.IDENTITY;
            double scale = warp.scale() * (remaining > 0 ? previous.size(remaining) : 1);
            if (!(scale >= 1.0 / 16 && scale <= 16)) return null;
            var rotation = actor.pose() instanceof Orb ? Quat.IDENTITY
                : Quat.fromMatrix(warp.orthogonal())
                    .mul(prior)
                    .normalized();
            if (!(actor.pose() instanceof Living)) {
                /*
                 * Items and blocks animate in model space. An XP orb always faces the camera.
                 */
                return rotation.isIdentity() && Math.abs(scale - 1) < 1e-8 ? null
                    : new Recovery(rotation, scale, 0, 0, 0, start);
            }
            /*
             * The living renderer already applies negative body yaw. Carry only the remaining model rotation.
             */
            float body = MathHelper.wrapAngleTo180_float(to.body - from.body);
            rotation = rotation.mul(Quat.axisAngleDegrees(Vec3D.UNIT_Y, body))
                .normalized();
            if (rotation.isIdentity() && Math.abs(scale - 1) < 1e-8) return null;
            float head = MathHelper.wrapAngleTo180_float(from.head + body - to.head);
            float yaw = MathHelper.wrapAngleTo180_float(from.yaw + body - to.yaw);
            float pitch = from.pitch - to.pitch;
            if (remaining > 0) {
                head += (float) (previous.head * remaining);
                yaw += (float) (previous.yaw * remaining);
                pitch += (float) (previous.pitch * remaining);
            }
            return new Recovery(rotation, scale, head, yaw, pitch, start);
        }
    }

    private static class Track {

        private final Step[] steps = new Step[2 * MAX_BUFFER];
        private int size;
        private Actor actor;
        private Recovery recovery;
        private WeakReference<Entity> stationary;
        private double expires;
        private Entity owner;
        private float fraction;
        private Sample cached;
        private Entity passenger;
        private Sample seated;

        private Step last() {
            return steps[size - 1];
        }

        private boolean through(PortalFace face, Actor target, Vec3D start, Vec3D end, Vec3D basis, double approach) {
            var portal = face.portal();
            var warp = portal.warp();
            var before = last();
            var mapped = warp.applyPoint(before.end)
                .add(basis);
            if (!mapped.isFinite() || !sameActor(actor, target, true)) return false;
            if (!EntityArrivalMessage.joins(mapped, start, end)) {
                /*
                 * Bridge at most two measured strides when wall clearance hides the last update.
                 */
                double stride = approach * warp.scale();
                if (!(stride > 0 && stride <= EntityArrivalMessage.MAX_WALK_STEP)
                    || start.distanceSquaredTo(end) <= WALK_SQUARED
                    || mapped.distanceSquaredTo(start) > 4 * stride * stride
                    || start.sub(mapped)
                        .dot(end.sub(start)) < 0)
                    return false;
            }
            if (tick + 1 - before.finish > HOLD) {
                if (!before.stopped() || tick > expires || mapped.distanceSquaredTo(start) > STEP_EPSILON_SQUARED)
                    return false;
                /*
                 * A resting actor may resume on the crossing step. Start gravity recovery at departure.
                 */
                before = before.resume(tick + 1);
                steps[0] = before;
                size = 1;
                recovery = null;
            }
            for (int i = 0; i < size; i++) steps[i] = steps[i].through(warp, basis);
            recovery = Recovery.carry(recovery, warp, before, last(), target);
            return true;
        }

        private void offer(Actor target, Vec3D start, Vec3D end, float limbSwing, float amount, float previousAmount,
            float weight, boolean crossing, boolean walkingApproach) {
            double now = tick + 1;
            var tail = size == 0 ? null : last();
            /*
             * Only through() can validate an arrival tail.
             */
            if (tail != null && !crossing
                && (!sameActor(actor, target, false) || now - tail.finish > HOLD
                    || !EntityArrivalMessage.joins(tail.end, start, end))) {
                size = 0;
                tail = null;
                recovery = null;
            }
            if (tail == null && !crossing) start = trackedStart(target, start);
            int remove = 0;
            while (remove + 1 < size && steps[remove + 1].finish <= now) remove++;
            if (remove > 0) {
                size -= remove;
                System.arraycopy(steps, remove, steps, 0, size);
            }
            /*
             * Start immediately and build a one-step buffer gradually while walking.
             */
            double reserve = start.distanceSquaredTo(end) <= WALK_SQUARED ? 1 : 0;
            double begin = tail == null ? now : Math.max(now, tail.finish);
            double duration = 1 + Math.max(-0.25, Math.min(0.125, (now + reserve - begin) * 0.25));
            if (tail != null && start.distanceSquaredTo(tail.end) > STEP_EPSILON_SQUARED) {
                start = tail.end;
                duration += 1;
            }
            if (crossing && (tail == null ? walkingApproach : tail.start.distanceSquaredTo(tail.end) <= WALK_SQUARED)) {
                /*
                 * Apply the exit clearance during the new step so the last visible approach remains continuous.
                 */
                duration = Math.max(duration, Math.min(3, start.distanceTo(end) / EntityArrivalMessage.MAX_WALK_STEP));
            }
            if (size == steps.length) {
                start = tail.start;
                begin = tail.begin;
                duration = tail.finish - begin;
                size--;
            }
            if (begin + duration > now + MAX_BUFFER) {
                /*
                 * Compress only the unseen part of a burst, retaining the current frame and its previous pose.
                 */
                int first = size;
                while (first > 0 && steps[first - 1].begin >= now) first--;
                double from = first == size ? begin : steps[first].begin;
                double factor = (now + MAX_BUFFER - from) / (begin + duration - from);
                for (int i = first; i < size; i++) steps[i] = steps[i].retime(from, factor);
                if (recovery != null) recovery = recovery.retime(from, factor);
                begin = from + (begin - from) * factor;
                duration *= factor;
            }
            float head = target.pose() instanceof Living pose ? pose.head() : target.yaw();
            float body = target.pose() instanceof Living pose ? pose.body() : target.yaw();
            steps[size++] = new Step(
                start,
                end,
                head,
                body,
                target.yaw(),
                target.pitch(),
                limbSwing,
                amount,
                previousAmount,
                weight,
                begin,
                begin + duration);
            actor = target;
            stationary = null;
            expires = last().finish + (last().stopped() ? STOP_HOLD : HOLD + RELEASE);
            clearSamples();
        }

        /*
         * Start at the position already on screen when the vanilla tracker rounded a resting animal to 1/32.
         */
        private static Vec3D trackedStart(Actor actor, Vec3D start) {
            var world = Minecraft.getMinecraft().theWorld;
            if (world == null || world.provider.dimensionId != actor.dimension()) return start;
            var entity = world.getEntityByID(actor.id());
            if (entity == null || !matches(actor, entity)
                || entity.lastTickPosX != entity.posX
                || entity.lastTickPosY != entity.posY
                || entity.lastTickPosZ != entity.posZ) return start;
            var position = new Vec3D(entity.posX, entity.posY, entity.posZ);
            return position.approxEquals(start, 1.0 / 32) ? position : start;
        }

        private void clearSamples() {
            owner = null;
            cached = null;
            passenger = null;
            seated = null;
        }

        private boolean expired() {
            clearSamples();
            return tick > expires;
        }

        private boolean hold(Entity entity, Step step, double time) {
            if (step != last() || time < expires - RELEASE) return true;
            var eye = step.end.add(0, entity.getEyeHeight(), 0);
            for (var face : ClientPortals.nearby(entity.dimension, eye, 2)) {
                if (face.portal()
                    .distanceTo(eye) > 2) continue;
                if (stationary == null) stationary = new WeakReference<>(entity);
                expires = time + STOP_HOLD;
                return true;
            }
            return false;
        }

        private Sample sample(Entity entity, float partial) {
            if (owner == entity && fraction == partial) return cached;
            if (stationary != null && stationary.get() != entity && !handoff(stationary.get(), entity)) return null;
            owner = entity;
            fraction = partial;
            passenger = null;
            seated = null;
            cached = matches(actor, entity) ? interpolate(entity, partial) : null;
            return cached;
        }

        /**
         * Rotate the native seat offset around the mount's pivot while keeping the rider's own animation.
         */
        private Sample seated(Entity mount, Entity rider, float partial) {
            var root = sample(mount, partial);
            if (root == null) return null;
            if (passenger == rider) return seated;
            var offset = new Vec3D(rider.posX - mount.posX, rider.posY - mount.posY, rider.posZ - mount.posZ);
            if (mount.ticksExisted > 0 && rider.ticksExisted > 0) {
                var previous = new Vec3D(
                    rider.lastTickPosX - mount.lastTickPosX,
                    rider.lastTickPosY - mount.lastTickPosY,
                    rider.lastTickPosZ - mount.lastTickPosZ);
                if (previous.distanceSquaredTo(offset) <= 1) offset = previous.lerp(offset, partial);
            }
            if (root.adjusted()) {
                double height = eyeOffset(rider) - eyeOffset(mount);
                offset = root.tilt.rotate(offset.add(0, height, 0))
                    .mul(root.scale)
                    .add(0, -height, 0);
            }
            passenger = rider;
            seated = new Sample(root.position.add(offset), 0, 0, 0, 0, 0, 0, 0, 0, root.tilt, root.scale);
            return seated;
        }

        /**
         * A proxy and its matched live tracker can alternate while the observer crosses a portal.
         */
        private boolean handoff(Entity previous, Entity current) {
            var world = Minecraft.getMinecraft().theWorld;
            if (previous == null || world == null
                || world.provider.dimensionId != actor.dimension()
                || !(ClientPortals.terrain()
                    .blocks(actor.dimension()) instanceof RemoteBlocks remote))
                return false;
            var nativeActor = world.getEntityByID(actor.id());
            var proxy = remote.actors()
                .entity(actor.id());
            if (!(previous == nativeActor && current == proxy || previous == proxy && current == nativeActor))
                return false;
            if (!matches(actor, current)) return false;
            stationary = new WeakReference<>(current);
            return true;
        }

        private Sample interpolate(Entity entity, float partial) {
            double time = tick + (double) partial;
            int index = size - 1;
            while (index > 0 && time < steps[index].begin) index--;
            var step = steps[index];
            var prior = index > 0 ? steps[index - 1] : null;
            float t = (float) Math.max(0, Math.min(1, (time - step.begin) / (step.finish - step.begin)));
            float weight = prior == null ? step.weight : prior.weight + (step.weight - prior.weight) * t;
            if (!(weight > 0)) return null;

            var point = step.start.lerp(step.end, t);
            /*
             * A new proxy may render before its previous position is set.
             */
            double x = entity.posX, y = entity.posY, z = entity.posZ;
            if (entity.ticksExisted != 0) {
                x = entity.lastTickPosX + (x - entity.lastTickPosX) * partial;
                y = entity.lastTickPosY + (y - entity.lastTickPosY) * partial;
                z = entity.lastTickPosZ + (z - entity.lastTickPosZ) * partial;
            }
            var nativePoint = new Vec3D(x, y, z);
            if (!(nativePoint.distanceSquaredTo(point) <= 16)) return null;
            double idle = time - step.finish;
            float animation = weight;
            if (idle > HOLD) {
                animation *= (float) Math.max(0, 1 - (idle - HOLD) / RELEASE);
                boolean stopped = step.stopped() && Math.abs(x - point.x()) <= TRACKER_EPSILON
                    && Math.abs(y - point.y()) <= TRACKER_EPSILON
                    && Math.abs(z - point.z()) <= TRACKER_EPSILON;
                if (!stopped) weight = animation;
                else if (!hold(entity, step, time)) weight *= (float) Math.min(1, (expires - time) / RELEASE);
                if (!(weight > 0)) return null;
            }
            if (weight < 1) point = nativePoint.lerp(point, weight);
            /*
             * The native item, orb and fuse clocks own their animation even during a position handoff.
             */
            if (recovery != null && (entity instanceof EntityOtherPlayerMP || !(entity instanceof EntityLivingBase))) {
                double remaining = recovery.remaining(time) * animation;
                if (remaining > 0) return new Sample(
                    point,
                    0,
                    0,
                    0,
                    0,
                    0,
                    0,
                    0,
                    0,
                    recovery.rotation(remaining),
                    recovery.size(remaining));
            }
            if (!(entity instanceof EntityLivingBase) || entity instanceof EntityPlayer)
                return new Sample(point, 0, 0, 0, 0, 0, 0, 0, 0, Quat.IDENTITY, 1);

            float head = prior == null ? step.head : turn(prior.head, step.head, t);
            float body = prior == null ? step.body : turn(prior.body, step.body, t);
            float yaw = prior == null ? step.yaw : turn(prior.yaw, step.yaw, t);
            float pitch = prior == null ? step.pitch : turn(prior.pitch, step.pitch, t);
            float amount = step.previousAmount + (step.amount - step.previousAmount) * t;
            float swing = step.limbSwing - (1 - t) * step.amount + (1 - partial) * amount;
            var rotation = Quat.IDENTITY;
            double scale = 1;
            if (recovery != null) {
                double remaining = recovery.remaining(time) * animation;
                if (remaining > 0) {
                    rotation = recovery.rotation(remaining);
                    scale = recovery.size(remaining);
                    head += (float) (recovery.head * remaining);
                    yaw += (float) (recovery.yaw * remaining);
                    pitch += (float) (recovery.pitch * remaining);
                }
            }
            return new Sample(point, animation, head, body, yaw, pitch, swing, amount, amount, rotation, scale);
        }
    }

    /**
     * The local player's position already includes the standing eye height. Remote player positions start at the feet.
     */
    public static double eyeOffset(Entity entity) {
        if (!(entity instanceof EntityPlayer player)) return entity.getEyeHeight();
        double offset = player.getEyeHeight() - player.getDefaultEyeHeight();
        return player instanceof EntityOtherPlayerMP ? 1.62F + offset : offset;
    }

    public record Sample(Vec3D position, float weight, float head, float body, float yaw, float pitch, float limbSwing,
        float amount, float previousAmount, Quat tilt, double scale) {

        public boolean adjusted() {
            return tilt != Quat.IDENTITY || scale != 1;
        }

        public Box3D body(Entity entity, AxisAlignedBB box) {
            double height = eyeOffset(entity);
            var center = new Vec3D(entity.posX, entity.posY + height, entity.posZ);
            var warp = Warp.between(center, position.add(0, height, 0), tilt, scale, null);
            return warp.applyBox(new Box3D(box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ));
        }

        public float rotation(float nativeYaw) {
            return turn(nativeYaw, yaw, weight);
        }

        public Pose apply(Entity entity, double x, double y, double z) {
            if (!adjusted() && weight <= 0) return null;
            return new Pose(entity, this, x, y, z);
        }
    }

    public static class Pose implements AutoCloseable {

        private final EntityLivingBase entity;
        private final float head;
        private final float lastHead;
        private final float body;
        private final float lastBody;
        private final float yaw;
        private final float lastYaw;
        private final float pitch;
        private final float lastPitch;
        private final float swing;
        private final float amount;
        private final float lastAmount;

        private final boolean adjusted;

        private Pose(Entity mover, Sample sample, double x, double y, double z) {
            entity = mover instanceof EntityLivingBase living && !(mover instanceof EntityPlayer) && sample.weight > 0
                ? living
                : null;
            adjusted = sample.adjusted();
            if (adjusted) {
                var axis = sample.tilt.axis();
                double eye = y + eyeOffset(mover);
                GL11.glMatrixMode(GL11.GL_MODELVIEW);
                GL11.glPushMatrix();
                GL11.glTranslated(x, eye, z);
                GL11.glRotated(Math.toDegrees(sample.tilt.angle()), axis.x(), axis.y(), axis.z());
                if (sample.scale != 1) GL11.glScaled(sample.scale, sample.scale, sample.scale);
                GL11.glTranslated(-x, -eye, -z);
            }
            if (entity == null) {
                head = lastHead = body = lastBody = yaw = lastYaw = pitch = lastPitch = swing = amount = lastAmount = 0;
                return;
            }
            head = entity.rotationYawHead;
            lastHead = entity.prevRotationYawHead;
            body = entity.renderYawOffset;
            lastBody = entity.prevRenderYawOffset;
            yaw = entity.rotationYaw;
            lastYaw = entity.prevRotationYaw;
            pitch = entity.rotationPitch;
            lastPitch = entity.prevRotationPitch;
            swing = entity.limbSwing;
            amount = entity.limbSwingAmount;
            lastAmount = entity.prevLimbSwingAmount;
            float t = sample.weight;
            entity.rotationYawHead = turn(head, sample.head, t);
            entity.prevRotationYawHead = turn(lastHead, sample.head, t);
            entity.renderYawOffset = turn(body, sample.body, t);
            entity.prevRenderYawOffset = turn(lastBody, sample.body, t);
            entity.rotationYaw = turn(yaw, sample.yaw, t);
            entity.prevRotationYaw = turn(lastYaw, sample.yaw, t);
            entity.rotationPitch = turn(pitch, sample.pitch, t);
            entity.prevRotationPitch = turn(lastPitch, sample.pitch, t);
            /*
             * Living models consume a periodic stride. A fresh proxy may be thousands of cycles behind its source.
             */
            double phase = Math.IEEEremainder((double) sample.limbSwing - swing, WALK_PERIOD);
            entity.limbSwing = t >= 1 ? sample.limbSwing : swing + (float) (phase * t);
            entity.limbSwingAmount = amount + (sample.amount - amount) * t;
            entity.prevLimbSwingAmount = lastAmount + (sample.previousAmount - lastAmount) * t;
        }

        @Override
        public void close() {
            if (entity != null) {
                entity.rotationYawHead = head;
                entity.prevRotationYawHead = lastHead;
                entity.renderYawOffset = body;
                entity.prevRenderYawOffset = lastBody;
                entity.rotationYaw = yaw;
                entity.prevRotationYaw = lastYaw;
                entity.rotationPitch = pitch;
                entity.prevRotationPitch = lastPitch;
                entity.limbSwing = swing;
                entity.limbSwingAmount = amount;
                entity.prevLimbSwingAmount = lastAmount;
            }
            if (adjusted) {
                GL11.glMatrixMode(GL11.GL_MODELVIEW);
                GL11.glPopMatrix();
            }
        }
    }

    private static float turn(float from, float to, float t) {
        return from + MathHelper.wrapAngleTo180_float(to - from) * t;
    }

    private static long key(int dimension, int id) {
        return (long) dimension << 32 | id & 0xFFFFFFFFL;
    }

    private static boolean sameActor(Actor before, Actor after, boolean crossing) {
        if (before.player() != null || after.player() != null)
            return before.id() == after.id() && before.player() != null
                && before.player()
                    .equals(after.player());
        /*
         * Forge may replace a plain drop with the stack's custom entity during a committed crossing.
         */
        if (crossing && before.pose() instanceof Drop original && after.pose() instanceof Drop moved)
            return original.item() == moved.item() && original.damage() == moved.damage();
        return before.type()
            .equals(after.type());
    }

    private static boolean otherPlayer(Actor actor) {
        var local = Minecraft.getMinecraft().thePlayer;
        return local != null && local.getEntityId() != actor.id()
            && !local.getUniqueID()
                .equals(actor.player());
    }

    protected static boolean matches(Actor actor, Entity entity) {
        if (actor.player() == null) {
            if (entity instanceof EntityPlayer) return false;
            return actor.pose() instanceof Drop drop ? SceneActors.carries(entity, drop) : actor.matchesType(entity);
        }
        if (!(entity instanceof EntityOtherPlayerMP player) || player.getEntityId() != actor.id()
            || !actor.player()
                .equals(player.getUniqueID())
            || !actor.player()
                .equals(
                    player.getGameProfile()
                        .getId())
            || player.isInvisible()
            || player.isPlayerSleeping()
            || !otherPlayer(actor)) return false;
        var world = Minecraft.getMinecraft().theWorld;
        if (world != null && world.provider.dimensionId == entity.dimension
            && world.getEntityByID(actor.id()) == entity) return true;
        return ClientPortals.terrain()
            .blocks(entity.dimension) instanceof RemoteBlocks remote
            && remote.actors()
                .entity(actor.id()) == entity;
    }

    /**
     * Identify stationary bodies by the instance drawn through this opening. Tracker IDs can be reused.
     */
    public static void displayed(Entity entity) {
        if (DISPLAYED.size() >= LIMIT || entity.isDead
            || !entity.addedToChunk
            || !PortalConfig.seamlessTravel
            || entity.lastTickPosX != entity.posX
            || entity.lastTickPosY != entity.posY
            || entity.lastTickPosZ != entity.posZ
            || DISPLAYED.containsKey(entity)) return;
        DISPLAYED.put(entity, new Vec3D(entity.posX, entity.posY, entity.posZ));
    }

    /**
     * Bridge vanilla's 1/32-block quantization in the source coordinate system before rotation and scaling.
     */
    public static Vec3D departure(Actor actor, PortalFace face, int departing, Vec3D start, Vec3D basis) {
        if (DISPLAYED.isEmpty()) return start;
        var client = Minecraft.getMinecraft();
        var world = client.theWorld;
        var portal = face.portal();
        if (world == null || !portal.dimension()
            .equals(Integer.toString(world.provider.dimensionId))
            || !portal.targetDimension()
                .equals(Integer.toString(actor.dimension()))
            || TRACKS.containsKey(key(world.provider.dimensionId, departing))) return start;
        var entity = world.getEntityByID(departing);
        var position = DISPLAYED.get(entity);
        if (position == null || entity.worldObj != world
            || entity.dimension != world.provider.dimensionId
            || entity.isDead
            || !entity.addedToChunk
            || retired(entity)
            || !matches(actor, entity)
            || entity.posX != position.x()
            || entity.posY != position.y()
            || entity.posZ != position.z()) return start;
        var end = new Vec3D(actor.x(), actor.y(), actor.z());
        if (!start.isFinite() || start.distanceSquaredTo(end) > 16) return start;
        var warp = portal.warp();
        if (!position.approxEquals(
            warp.inverse()
                .applyPoint(start.sub(basis)),
            1.0 / 32)) return start;
        var mapped = warp.applyPoint(position)
            .add(basis);
        return mapped.distanceSquaredTo(end) <= 16 ? mapped : start;
    }

    public static void accept(Actor actor, Vec3D previous, float limbSwing, float amount, float previousAmount,
        float distance, PortalFace face, int departing, Vec3D basis) {
        if (!PortalConfig.renderEntities || !PortalConfig.seamlessTravel
            || actor.player() != null && (!otherPlayer(actor) || departing >= 0 && departing != actor.id())
            || !previous.isFinite()
            || !basis.isFinite()
            || !Float.isFinite(distance)
            || !Float.isFinite(limbSwing)
            || !Float.isFinite(amount)
            || !Float.isFinite(previousAmount)
            || !Float.isFinite(actor.yaw())
            || !Float.isFinite(actor.pitch())) return;
        int range = EntityArrivalMessage.motionRange(actor);
        if (range == 0 || distance < 0 || distance > range) return;
        var end = new Vec3D(actor.x(), actor.y(), actor.z());
        if (!end.isFinite() || previous.distanceSquaredTo(end) > 16) return;
        long key = key(actor.dimension(), actor.id());
        boolean crossing = departing >= 0;
        boolean matched = crossing && face != null
            && face.portal()
                .targetDimension()
                .equals(Integer.toString(actor.dimension()));
        boolean walkingApproach = matched && actor.player() == null
            && distance > 0
            && distance <= EntityArrivalMessage.MAX_WALK_STEP;
        Track track = null;
        if (matched) {
            long source = key(
                Integer.parseInt(
                    face.portal()
                        .dimension()),
                departing);
            var prior = TRACKS.get(source);
            if (prior != null && prior.through(face, actor, previous, end, basis, walkingApproach ? distance : 0)) {
                if (key != source) TRACKS.remove(source);
                track = prior;
            }
        } else if (!crossing) track = TRACKS.get(key);
        boolean fresh = track == null;
        if (fresh) {
            if (TRACKS.size() >= LIMIT && !TRACKS.containsKey(key)) return;
            track = new Track();
        }
        float fade = Math.max(0, Math.min(1, (range - distance) * .5F));
        float weight = fade * fade * (3 - 2 * fade);
        track.offer(actor, previous, end, limbSwing, amount, previousAmount, weight, crossing, walkingApproach);
        if (fresh && matched && !(actor.pose() instanceof Living)) track.recovery = Recovery.carry(
            null,
            face.portal()
                .warp(),
            null,
            track.last(),
            actor);
        TRACKS.put(key, track);
    }

    public static void retire(int source, int previous, Actor target) {
        var world = Minecraft.getMinecraft().theWorld;
        if (!PortalConfig.renderEntities || !PortalConfig.renderPortals
            || target == null
            || world == null
            || world.provider.dimensionId != source
            || target.dimension() == source
            || !(ClientPortals.terrain()
                .blocks(target.dimension()) instanceof RemoteBlocks remote)
            || remote.actors()
                .entity(target.id()) == null)
            return;
        var old = world.getEntityByID(previous);
        if (old == null || old.isDead || !matches(target, old)) return;
        if (target.player() != null && !matches(
            target,
            remote.actors()
                .entity(target.id())))
            return;
        RETIRED.put(old, tick);
        TRACKS.remove(key(source, previous));
    }

    public static boolean retired(Entity entity) {
        return !RETIRED.isEmpty() && RETIRED.containsKey(entity);
    }

    /**
     * Transfer the pose before either world drops its index entry.
     */
    protected static void takeOver(Entity proxy, Entity live) {
        if (proxy == null || TRACKS.isEmpty()) return;
        var track = TRACKS.get(key(live.dimension, live.getEntityId()));
        if (track != null && track.stationary != null && track.stationary.get() == proxy && track.handoff(proxy, live))
            track.clearSamples();
    }

    public static AxisAlignedBB bounds(Entity entity, AxisAlignedBB box, float partial) {
        if (box == null || entity instanceof EntityPlayer) return box;
        var sample = sample(entity, partial);
        if (sample == null) return box;
        if (sample.adjusted()) {
            var body = sample.body(entity, box);
            return AxisAlignedBB
                .getBoundingBox(body.minX(), body.minY(), body.minZ(), body.maxX(), body.maxY(), body.maxZ());
        }
        var point = sample.position();
        return box.getOffsetBoundingBox(point.x() - entity.posX, point.y() - entity.posY, point.z() - entity.posZ);
    }

    public static Sample sample(Entity entity, float partial) {
        if (TRACKS.isEmpty() || entity.isDead
            || entity instanceof EntityPlayer && !(entity instanceof EntityOtherPlayerMP)) return null;
        var root = entity.ridingEntity == null ? entity : entity.ridingEntity;
        var track = TRACKS.get(key(root.dimension, root.getEntityId()));
        if (track == null || root != entity && root.riddenByEntity != entity) return null;
        if (root.riddenByEntity != null) {
            if (PortalRelations.motionPassenger(root) == null) return null;
            return root == entity ? track.sample(root, partial) : track.seated(root, entity, partial);
        }
        if (EntityArrivalMessage.motionRange(root) == 0
            || root instanceof EntityLivingBase living && living.deathTime > 0
            || !root.isEntityAlive()
            || !PortalRelations.independent(root)) return null;
        return track.sample(root, partial);
    }

    public static void tick() {
        tick++;
        if (!DISPLAYED.isEmpty()) DISPLAYED.clear();
        if (!RETIRED.isEmpty()) RETIRED.entrySet()
            .removeIf(
                entry -> entry.getKey().isDead || entry.getKey().worldObj != Minecraft.getMinecraft().theWorld
                    || tick - entry.getValue() >= 2);
        if (TRACKS.isEmpty()) return;
        if (!PortalConfig.renderEntities || !PortalConfig.seamlessTravel || Minecraft.getMinecraft().theWorld == null) {
            clear();
            return;
        }
        TRACKS.values()
            .removeIf(Track::expired);
    }

    public static void clear() {
        TRACKS.clear();
        RETIRED.clear();
        DISPLAYED.clear();
    }
}
