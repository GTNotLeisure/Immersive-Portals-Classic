package dev.immersiveportals.classic.client.render;

import java.util.List;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.MovingObjectPosition.MovingObjectType;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;

import org.lwjgl.opengl.GL11;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.LookAngles;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.portal.LoadedRay;
import dev.immersiveportals.classic.portal.PortalRay;
import dev.immersiveportals.classic.travel.GravityTransition;
import dev.immersiveportals.classic.travel.PortalContact;
import dev.immersiveportals.classic.travel.TravelMessage;

public class PortalCameraTrace implements AutoCloseable {

    private static final double EPSILON = 1e-5;
    private static PortalCameraTrace active;
    private static Turn turn;
    private static Clearance clearance;
    private static Continuation continuation;
    private static int obstructedView;
    private final Minecraft client;
    private final Vec3D pivot;
    private final Quat offset;
    private final float height;
    private final float partial;
    private Vec3D boom;
    private List<PortalFace> faces;
    private PortalFace passed;
    private PortalFace waiting;
    private double reach;
    private boolean missing;
    private boolean obstructed;
    private MovingObjectPosition result;
    private boolean tracing;
    private boolean checkedContinuation;

    private static class Turn {

        private static final double RAMP = .2;
        private static final double MAX_FRAME_DEGREES = 10;
        private final UUID viewer;
        private final int dimension;
        private Quat offset;
        private final float roll;
        private double duration;
        private double degrees;
        private double stepLimit;
        private Quat displayed;
        private long previous;
        private double progress;
        private double remaining = 1;
        private boolean sampled;

        private Turn(UUID viewer, int dimension, Quat offset, float roll, double degrees) {
            this.viewer = viewer;
            this.dimension = dimension;
            this.offset = displayed = offset;
            this.roll = roll;
            include(degrees);
        }

        /*
         * A late model sample changes only future increments. The displayed pose and normalized progress stay put.
         */
        private void include(double angle) {
            if (!(angle > degrees) || !Double.isFinite(angle)) return;
            degrees = angle;
            duration = (140 + degrees) * 1_000_000;
            stepLimit = (1 - RAMP) * MAX_FRAME_DEGREES / Math.max(MAX_FRAME_DEGREES, degrees);
        }

        private Quat sample() {
            if (sampled) return displayed;
            sampled = true;
            long now = System.nanoTime();
            if (previous != 0) progress += Math.min((now - previous) / duration, stepLimit);
            previous = now;
            if (progress >= 1) {
                remaining = 0;
                return displayed = Quat.IDENTITY;
            }
            if (progress > 0) {
                remaining = 1 - ease(progress);
                if (offset != Quat.IDENTITY) displayed = Quat.slerp(Quat.IDENTITY, offset, remaining);
            }
            return displayed;
        }

        private static double ease(double t) {
            if (t > 1 - RAMP) return 1 - ease(1 - t);
            if (t >= RAMP) return (t - RAMP * .5) / (1 - RAMP);
            double x = t / RAMP;
            return RAMP * x * x * x * (1 - .5 * x) / (1 - RAMP);
        }
    }

    public static void finishFrame() {
        if (continuation != null && continuation.clearance.deadline - System.nanoTime() <= 0) continuation = null;
        if (turn == null) return;
        if (turn.remaining == 0) turn = null;
        else turn.sampled = false;
    }

    protected static double turnRemaining() {
        return turn == null ? 0 : turn.remaining;
    }

    protected static void includeModelTurn(double degrees) {
        if (turn != null) turn.include(degrees);
    }

    public static void resetTurn() {
        PortalCameraExit.reset();
        obstructedView = 0;
        turn = null;
        clearance = null;
        continuation = null;
    }

    public static void arrive(Minecraft client, float sourceYaw, float sourcePitch, float sourceRoll, float targetRoll,
        Quat rotation) {
        var previous = turn;
        obstructedView = 0;
        turn = null;
        if (continuation != null && (!continuation.clearance.entrance.equals(PortalHandoff.terrainFace())
            || !clear(client.theWorld, continuation.clearance.air, true))) continuation = null;
        var player = client.thePlayer;
        if (client.gameSettings.thirdPersonView == 0 || player == null
            || client.gameSettings.debugCamEnable
            || !PortalConfig.renderPortals
            || !PortalConfig.seamlessTravel
            || PortalConfig.maxDepth <= 0) return;
        var viewer = player.getUniqueID();
        /*
         * Rear and front views share a world-space turn. Only the direction of the camera boom changes.
         */
        boolean continuing = previous != null && previous.viewer.equals(viewer);
        var carried = continuing ? rotation.mul(previous.displayed) : rotation;
        var delta = carried.mul(Quat.axisAngleDegrees(Vec3D.UNIT_Y, -sourceYaw))
            .mul(Quat.axisAngleDegrees(Vec3D.UNIT_X, sourcePitch))
            .mul(Quat.axisAngleDegrees(Vec3D.UNIT_Z, sourceRoll - targetRoll))
            .mul(Quat.axisAngleDegrees(Vec3D.UNIT_X, -player.rotationPitch))
            .mul(Quat.axisAngleDegrees(Vec3D.UNIT_Y, player.rotationYaw))
            .normalized()
            .canonical();
        if (delta.isIdentity()) delta = Quat.IDENTITY;
        double degrees = Math
            .max(Math.toDegrees(rotation.angle()), Math.toDegrees(delta.angle()) + Math.abs(targetRoll));
        if (continuing) degrees = Math.max(degrees, previous.degrees * previous.remaining);
        if (degrees > .001) turn = new Turn(viewer, player.dimension, delta, targetRoll, degrees);
    }

    private PortalCameraTrace(Minecraft client, float partial) {
        this.client = client;
        this.partial = partial;
        var viewer = client.renderViewEntity;
        height = 1.62F - viewer.yOffset;
        pivot = client.gameSettings.thirdPersonView == 0 ? null : PortalViewTransition.pivot(client, partial);
        offset = turn == null ? Quat.IDENTITY : turn.sample();
    }

    public static float displayedRoll(Minecraft client) {
        var player = client.thePlayer;
        if (turn != null && player != null
            && turn.dimension == player.dimension
            && turn.viewer.equals(player.getUniqueID())) return (float) (turn.roll * turn.remaining);
        return GravityTransition.displayedRoll(player);
    }

    public float roll() {
        if (turn == null) return GravityTransition.cameraRoll(client.renderViewEntity, partial);
        GravityTransition.followRoll(client.renderViewEntity, turn.remaining);
        return (float) (turn.roll * turn.remaining);
    }

    public static PortalCameraTrace begin(Minecraft client, float partial) {
        if (active != null || !client.func_152345_ab() || PortalRenderer.isRenderingPortalView()) return null;
        int perspective = client.gameSettings.thirdPersonView;
        if (perspective != obstructedView) obstructedView = 0;
        if (perspective == 0 && turn == null) return null;
        if (PortalCompatibility.renderingShadows()) return null;
        var player = client.thePlayer;
        if (!PortalConfig.renderPortals || !PortalConfig.seamlessTravel
            || PortalConfig.maxDepth <= 0
            || client.gameSettings.debugCamEnable
            || player == null
            || client.renderViewEntity != player
            || client.theWorld == null
            || player.isPlayerSleeping()
            || player.isDead) {
            obstructedView = 0;
            turn = null;
            return null;
        }
        if (turn != null && (player.dimension != turn.dimension || !turn.viewer.equals(player.getUniqueID())))
            turn = null;
        if (perspective == 0) {
            if (turn == null || turn.roll == 0 || turn.remaining == 0) {
                turn = null;
                return null;
            }
            /*
             * Release yaw and pitch immediately while the displayed roll finishes on the same frame clock.
             */
            turn.offset = turn.displayed = Quat.IDENTITY;
        }
        return active = new PortalCameraTrace(client, partial);
    }

    /*
     * Rotate the whole boom around the vanilla eye pivot, leaving the player's network and aiming pose untouched.
     */
    public void orient() {
        if (offset == Quat.IDENTITY) return;
        var axis = offset.axis();
        if (height != 0) GL11.glTranslatef(0, height, 0);
        GL11.glRotated(-Math.toDegrees(offset.angle()), axis.x(), axis.y(), axis.z());
        if (height != 0) GL11.glTranslatef(0, -height, 0);
    }

    private Vec3D boom() {
        if (boom == null) {
            var viewer = client.renderViewEntity;
            float yaw = viewer.prevRotationYaw + (viewer.rotationYaw - viewer.prevRotationYaw) * partial;
            float pitch = viewer.prevRotationPitch + (viewer.rotationPitch - viewer.prevRotationPitch) * partial;
            var forward = offset.rotate(LookAngles.direction(yaw, pitch));
            boom = client.gameSettings.thirdPersonView == 2 ? forward : forward.negate();
        }
        return boom;
    }

    @Override
    public void close() {
        if (active != this) return;
        active = null;
        obstructedView = obstructed ? client.gameSettings.thirdPersonView : 0;
        if (waiting != null) PortalCameraExit.waiting(waiting, pivot.addScaled(boom(), reach));
    }

    public static PortalCameraTrace current(World world) {
        var scope = active;
        return scope != null && scope.pivot != null
            && !scope.tracing
            && scope.client.theWorld == world
            && scope.client.func_152345_ab() ? scope : null;
    }

    public MovingObjectPosition result() {
        return result;
    }

    /*
     * Retain only verified air bounds until the return view receives its first sections.
     */
    private record Clearance(UUID viewer, UUID entrance, UUID group, int source, int perspective, Box3D air,
        long deadline) {

        private boolean covers(UUID player, UUID face, UUID link, int dimension, int view, Vec3D start, Vec3D end,
            boolean awaitingSource) {
            return (awaitingSource || deadline - System.nanoTime() > 0) && dimension == source
                && view == perspective
                && viewer.equals(player)
                && entrance.equals(face)
                && group.equals(link)
                && air.contains(start)
                && air.contains(end);
        }
    }

    protected static Class<?> clearanceType() {
        return Clearance.class;
    }

    public static void depart(Minecraft client, TravelMessage message) {
        clearance = null;
        continuation = null;
        int view = client.gameSettings.thirdPersonView;
        var player = client.thePlayer;
        if (view == 0 || !message.seamless()
            || message.face() == null
            || !PortalConfig.renderPortals
            || PortalConfig.maxDepth <= 0
            || client.gameSettings.debugCamEnable
            || !client.func_152345_ab()
            || player == null
            || player != client.renderViewEntity
            || client.theWorld == null
            || player.worldObj != client.theWorld
            || player.dimension != message.source()
            || player.isPlayerSleeping()) return;
        var eye = PortalRay.eye(player);
        if (!eye.isFinite()) return;
        for (var face : ClientPortals.nearby(player.dimension, eye, 6)) {
            if (!message.face()
                .equals(
                    face.portal()
                        .id()))
                continue;
            var look = LookAngles.direction(player.rotationYaw, player.rotationPitch);
            if (turn != null && turn.viewer.equals(player.getUniqueID()) && turn.dimension == player.dimension)
                look = turn.displayed.rotate(look);
            if (!look.isFinite()) return;
            var air = Box3D.of(eye, eye.addScaled(look, view == 2 ? 4 : -4))
                .inflate(.75);
            if (clear(client.theWorld, air, false)) {
                clearance = new Clearance(
                    player.getUniqueID(),
                    message.face(),
                    face.group()
                        .id(),
                    player.dimension,
                    view,
                    air,
                    System.nanoTime() + 250_000_000L);
            }
            return;
        }
    }

    private static boolean clear(World world, Box3D box, boolean allowMissing) {
        if (box.minY() < 0 || box.maxY() >= 256
            || box.minX() < -30_000_000
            || box.minZ() < -30_000_000
            || box.maxX() >= 30_000_000
            || box.maxZ() >= 30_000_000) return false;
        try {
            for (int x = MathHelper.floor_double(box.minX()); x <= box.maxX(); x++) {
                for (int z = MathHelper.floor_double(box.minZ()); z <= box.maxZ(); z++) {
                    for (int y = MathHelper.floor_double(box.minY()); y <= box.maxY(); y++) {
                        if (!LoadedRay.present(world, x, y, z)) {
                            if (!allowMissing) return false;
                        } else if (world.getBlock(x, y, z) != Blocks.air) return false;
                    }
                }
            }
            return true;
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    private record Continuation(PortalSnapshot face, Clearance clearance) {}

    /*
     * Keep verified air beyond a second gate while native columns give way to remote copies.
     */
    private void rememberContinuation(PortalFace first, int dimension, Vec3D from, Vec3D to) {
        checkedContinuation = true;
        var player = client.thePlayer;
        if (player.ridingEntity != null || player.riddenByEntity != null || !PortalConfig.seamlessTravel) return;
        var entrance = first.portal()
            .id();
        long now = System.nanoTime();
        if (continuation != null && continuation.clearance.entrance.equals(entrance)
            && continuation.clearance.deadline - now > 100_000_000L) return;
        var viewer = player.getUniqueID();
        PortalFace next = null;
        Vec3D entry = null;
        for (var candidate : ClientPortals.nearby(dimension, from, from.distanceTo(to) + .25)) {
            var portal = candidate.portal();
            if (candidate.group()
                .id()
                .equals(
                    first.group()
                        .id())
                || !portal.hasFlag(PortalFlags.VISIBLE)
                || !candidate.group()
                    .visibleTo(viewer))
                continue;
            double cut = portal.crossingFraction(from, to, 0);
            if (!Double.isFinite(cut)) continue;
            if (next != null || !usable(portal)
                || portal.hasFlag(PortalFlags.MIRROR)
                || Integer.parseInt(portal.targetDimension()) != dimension) return;
            next = candidate;
            entry = from.lerp(to, cut);
        }
        if (next == null) return;
        var warp = next.portal()
            .warp();
        var start = warp.applyPoint(entry);
        var target = warp.applyPoint(to);
        double length = start.distanceTo(target);
        if (!(length > EPSILON && length <= 4.25)) return;
        var air = Box3D.of(start, start.lerp(target, 4.25 / length))
            .inflate(.75);
        if (clear(client.theWorld, air, false)) {
            var saved = new Clearance(
                viewer,
                entrance,
                next.group()
                    .id(),
                dimension,
                client.gameSettings.thirdPersonView,
                air,
                now + 150_000_000L);
            continuation = new Continuation(next.portal(), saved);
        }
    }

    private boolean returning(PortalFace face, int dimension, Vec3D from, Vec3D to) {
        boolean local = dimension == client.thePlayer.dimension;
        var saved = clearance;
        if (local) {
            if (continuation == null || continuation.face != face.portal()) return false;
            saved = continuation.clearance;
        }
        if (saved == null || !saved.covers(
            client.thePlayer.getUniqueID(),
            PortalHandoff.terrainFace(),
            face.group()
                .id(),
            dimension,
            client.gameSettings.thirdPersonView,
            from,
            to,
            PortalCameraExit.temporary(face))) return false;
        /*
         * A loaded section beyond a missing one can already obstruct the camera.
         */
        var bounds = Box3D.of(from, to);
        if (local && !clear(client.theWorld, bounds, true)) return false;
        var blocks = ClientPortals.terrain()
            .blocks(dimension);
        return blocks == null || blocks instanceof World world && clear(world, bounds, true);
    }

    private static boolean sample(double offset) {
        return Math.abs(Math.abs(offset) - .1) <= EPSILON;
    }

    /*
     * Only the eight offset camera probes are eligible. Native code still owns the final boom length.
     */
    public boolean project(Vec3 a, Vec3 b, boolean liquids, boolean solid, boolean miss) {
        if (pivot == null || a == null
            || b == null
            || !sample(a.xCoord - pivot.x())
            || !sample(a.yCoord - pivot.y())
            || !sample(a.zCoord - pivot.z())) return false;
        /*
         * Keep measuring from each corner until the boom clears the wall, even after the return face retires.
         */
        boolean nativeProbe = offset == Quat.IDENTITY && obstructedView == 0;
        if (nativeProbe && faces != null && faces.isEmpty()) return false;
        /*
         * Vanilla adds the Z corner offset to the far X a second time. Remove it before measuring the native zoom.
         */
        double dx = b.xCoord - a.xCoord - (a.zCoord - pivot.z());
        double dy = b.yCoord - a.yCoord;
        double dz = b.zCoord - a.zCoord;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (!(length > EPSILON && length <= 64)) return false;
        if (faces == null) {
            reach = length;
            faces = ClientPortals.nearby(client.thePlayer.dimension, pivot, length + .5);
            if (!faces.isEmpty()) passed = crossedFace();
            faces = PortalCameraExit.probes(client, faces);
        }
        if (nativeProbe && faces.isEmpty()) return false;
        var from = PortalRay.point(a);
        var to = from.addScaled(boom(), length);
        missing = false;
        tracing = true;
        try {
            var hit = passed != null && !passed.portal()
                .isInFront(from) ? behind(from, to, length, liquids, solid, miss)
                    : project(from, to, length, liquids, solid, miss);
            result = cameraHit(hit, from, length);
            return true;
        } finally {
            tracing = false;
        }
    }

    private PortalFace crossedFace() {
        var player = client.thePlayer;
        if (player.ridingEntity != null || player.riddenByEntity != null) return null;
        for (var face : faces) {
            var portal = face.portal();
            if (!portal.hasFlag(PortalFlags.VISIBLE) || portal.hasFlag(PortalFlags.MIRROR)
                || !usable(portal)
                || !face.group()
                    .visibleTo(player.getUniqueID()))
                continue;
            if (PortalRenderer.headCrossed(portal, pivot, client.gameSettings.thirdPersonView)) return face;
        }
        return null;
    }

    private MovingObjectPosition behind(Vec3D from, Vec3D to, double length, boolean liquids, boolean solid,
        boolean miss) {
        var portal = passed.portal();
        double cut = portal.crossingFraction(to, from, 0);
        if (!Double.isFinite(cut)) return through(passed, from, from, to, liquids, solid, miss);
        /*
         * The head is already through. Trace the rear camera from the source side of the opening, not its back face.
         */
        double start = Math.min(1, 1 - cut + EPSILON / length);
        return trace(client.theWorld, from.lerp(to, start), to, liquids, solid, miss);
    }

    private MovingObjectPosition project(Vec3D from, Vec3D to, double length, boolean liquids, boolean solid,
        boolean miss) {
        double skip = 0;
        PortalFace first = null;
        double nearest = Double.POSITIVE_INFINITY;
        for (var face : faces) {
            var portal = face.portal();
            if (!portal.hasFlag(PortalFlags.VISIBLE) || portal.hasFlag(PortalFlags.MIRROR)
                || !face.group()
                    .visibleTo(client.thePlayer.getUniqueID()))
                continue;
            double fraction = portal.crossingFraction(from, to, 0);
            if (!portal.curved()) {
                if (face != passed && portal.signedDistance(pivot) < -EPSILON) continue;
                double gap = portal.signedDistance(from);
                if (gap <= 0 && portal.projectsInside(from) && portal.projectsInside(pivot)) {
                    if (portal.signedDistance(to) < 0) fraction = 0;
                    else if (gap < 0 && portal.hasFlag(PortalFlags.CROSS_COLLISION) && usable(portal)) {
                        /*
                         * An offset probe can start in the backing while the camera is moving away from it.
                         */
                        double cut = portal.surfaceFraction(from, to);
                        if (Double.isFinite(cut)) skip = Math.max(skip, Math.min(1, cut + EPSILON / length));
                    }
                }
            }
            if (PortalCameraExit.temporary(face) && fraction >= nearest) continue;
            if (PortalContact.precedes(face, fraction, first, nearest)) {
                nearest = fraction;
                first = face;
            }
        }
        var start = skip == 0 ? from : from.lerp(to, Math.min(skip, nearest));
        return first == null ? trace(client.theWorld, start, to, liquids, solid, miss)
            : through(first, start, from.lerp(to, nearest), to, liquids, solid, miss);
    }

    /*
     * Project corner hits onto the boom axis so their own offsets cannot push the camera through a wall.
     */
    private MovingObjectPosition cameraHit(MovingObjectPosition hit, Vec3D corner, double length) {
        if (hit == null || hit.typeOfHit == MovingObjectType.MISS) return hit;
        double distance = hit.hitVec == null ? 0
            : PortalRay.point(hit.hitVec)
                .sub(corner)
                .dot(boom());
        /*
         * Preserve every solid collision when estimating how far the boom could reach after a section arrives.
         */
        if (!missing && distance < reach) {
            reach = Math.max(0, distance);
            obstructed = true;
        }
        if (!(distance > 0)) return stop(pivot);
        return stop(pivot.addScaled(boom(), Math.min(distance, length)));
    }

    private static boolean usable(PortalSnapshot portal) {
        return portal.hasFlag(PortalFlags.TELEPORTABLE) && !portal.hasFlag(PortalFlags.CLOSING)
            && !PortalHandoff.denied(portal.id());
    }

    private World targetWorld(int dimension, Vec3D from) {
        return ClientPortals.terrain()
            .loadedWorld(
                client,
                dimension,
                MathHelper.floor_double(from.x()),
                MathHelper.floor_double(from.y()),
                MathHelper.floor_double(from.z()));
    }

    private MovingObjectPosition incomplete(PortalFace face, int dimension, Vec3D from, Vec3D target, Vec3D limit) {
        if (returning(face, dimension, from, target)) return null;
        if (PortalCameraExit.temporary(face)) {
            waiting = face;
            missing = true;
        }
        return stop(limit);
    }

    private MovingObjectPosition through(PortalFace face, Vec3D start, Vec3D entry, Vec3D end, boolean liquids,
        boolean solid, boolean miss) {
        var portal = face.portal();
        double approach = start.distanceTo(entry);
        if (approach > EPSILON) {
            var front = entry.lerp(start, EPSILON / approach);
            var local = trace(client.theWorld, start, front, liquids, solid, miss);
            if (local != null) return local;
        }
        if (!usable(portal)) return stop(entry);
        var warp = portal.warp();
        var exit = warp.applyPoint(entry);
        var target = warp.applyPoint(end);
        double remaining = exit.distanceTo(target);
        if (!(remaining > EPSILON)) return stop(entry);
        var from = exit.lerp(target, EPSILON / remaining);
        int dimension = Integer.parseInt(portal.targetDimension());
        var world = targetWorld(dimension, from);
        if (world == null) return incomplete(face, dimension, from, target, entry);
        try {
            double loaded = LoadedRay.loaded(world, from, target);
            if (loaded <= 0) return incomplete(face, dimension, from, target, entry);
            if (PortalRay.insideSolid(world, from)) return stop(entry);
            var limit = loaded >= 1 ? target : from.lerp(target, Math.max(0, loaded - EPSILON / remaining));
            var hit = trace(world, from, limit, liquids, solid, miss);
            if (hit == null && loaded >= 1) {
                if (!checkedContinuation && dimension == client.thePlayer.dimension
                    && approach < 1.5
                    && remaining <= 4.25) rememberContinuation(face, dimension, from, target);
                return null;
            }
            if (hit == null) return incomplete(
                face,
                dimension,
                from,
                target,
                warp.inverse()
                    .applyPoint(limit));
            var point = PortalRay.point(hit.hitVec);
            return stop(
                point.isFinite() ? warp.inverse()
                    .applyPoint(point) : entry);
        } catch (RuntimeException | LinkageError unavailable) {
            /*
             * A modded collision shape can require tile data that has not arrived with the remote section.
             */
            return stop(entry);
        }
    }

    private static MovingObjectPosition trace(World world, Vec3D start, Vec3D end, boolean liquids, boolean solid,
        boolean miss) {
        /*
         * A scaled camera extension can exceed the native limit of 200 voxel transitions.
         */
        double squared = start.distanceSquaredTo(end);
        int pieces = squared > 96 * 96 ? (int) Math.ceil(Math.sqrt(squared) / 96) : 1;
        var from = start;
        MovingObjectPosition last = null;
        for (int i = 1; i <= pieces; i++) {
            var to = i == pieces ? end : start.lerp(end, (double) i / pieces);
            var hit = world.func_147447_a(PortalRay.vector(from), PortalRay.vector(to), liquids, solid, miss);
            if (hit != null) {
                if (hit.typeOfHit != MovingObjectType.MISS) return hit;
                last = hit;
            }
            from = to;
        }
        return last;
    }

    private static MovingObjectPosition stop(Vec3D point) {
        return new MovingObjectPosition(
            MathHelper.floor_double(point.x()),
            MathHelper.floor_double(point.y()),
            MathHelper.floor_double(point.z()),
            -1,
            PortalRay.vector(point));
    }
}
