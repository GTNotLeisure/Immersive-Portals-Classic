package dev.immersiveportals.classic.client.render;

import java.util.Collection;

import net.minecraft.client.Minecraft;

import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.core.portal.Traversal;
import dev.immersiveportals.classic.portal.PortalRay;

public class PortalViewTransition {

    // A delayed server tick can span many rendered frames. Cancellation and position packets take precedence.
    private static final long PREDICTION_LIMIT = 2_500_000_000L;
    private static final double CAMERA_MARGIN = 0.25;
    public static final double PLANE_MARGIN = 0.001;
    private static final double MAX_STEP_SQUARED = 16;
    private Vec3D pivot;
    private Vec3D lastPoint;
    private PortalSnapshot crossing;
    private PortalSnapshot awaiting;
    private long deadline;
    private int correction;
    private int perspective;

    public void reset() {
        pivot = null;
        resetPrediction();
    }

    private void resetPrediction() {
        lastPoint = null;
        crossing = null;
        awaiting = null;
    }

    protected boolean awaitingCrossing(PortalSnapshot portal) {
        return awaiting != null && (portal == null || portal == awaiting);
    }

    protected boolean insideBacking(Minecraft client, float partial) {
        var face = crossing;
        if (face == null || correction != PortalHandoff.correction()
            || perspective != 0
            || PortalHandoff.denied(face.id())
            || !face.dimension()
                .equals(Integer.toString(client.thePlayer.dimension)))
            return false;
        var head = pivot(client, partial);
        return face.projectsInside(head)
            && Math.abs(face.signedDistance(head)) <= client.thePlayer.width * .5 + PortalSnapshot.WALL_INSET;
    }

    protected boolean headCrossed(PortalSnapshot portal, Vec3D head, int view) {
        if (perspective != view || correction != PortalHandoff.correction()
            || lastPoint == null
            || lastPoint.distanceSquaredTo(head) > MAX_STEP_SQUARED) return false;
        if (crossing != null) return crossing == portal && deadline > System.nanoTime()
            && !portal.isInFront(head)
            && portal.distanceTo(head) <= 16;
        return Double.isFinite(portal.crossingFraction(lastPoint, head, 0));
    }

    protected static Vec3D pivot(Minecraft client, float partial) {
        var viewer = client.renderViewEntity;
        return PortalRay.point(viewer.getPosition(partial))
            .add(0, 1.62F - viewer.yOffset, 0);
    }

    /**
     * Vanilla translates the first-person camera behind its pivot. Turning in place can otherwise move
     * the optical center through a two-sided portal without moving the player at all.
     */
    public PortalCamera anchor(Minecraft client, PortalCamera camera, Collection<PortalSnapshot> nearby,
        float partial) {
        var player = client.thePlayer;
        /*
         * A correction at the same coordinates can change the active face.
         */
        var previous = correction == PortalHandoff.correction() ? pivot : null;
        pivot = null;
        if (client.gameSettings.debugCamEnable || player != client.renderViewEntity
            || player.isPlayerSleeping()
            || !PortalConfig.renderPortals) return camera;
        var head = pivot(client, partial);
        if (previous != null && previous.distanceSquaredTo(head) > MAX_STEP_SQUARED) previous = null;
        pivot = head;
        var eye = camera.eye();
        boolean firstPerson = client.gameSettings.thirdPersonView == 0 && head.distanceSquaredTo(eye) <= 1;
        for (var portal : nearby) {
            if (!portal.hasFlag(PortalFlags.VISIBLE) || portal.hasFlag(PortalFlags.CLOSING)
                || !nearCamera(portal, head)
                || portal.distanceTo(head) > CAMERA_MARGIN) continue;
            // A polygon's bounding rectangle can include a hole or an empty corner next to the player.
            if (!portal.projectsInside(head) && (!firstPerson || !portal.projectsInside(camera.eye())
                && !Double.isFinite(portal.surfaceFraction(head, camera.eye())))) continue;
            var normal = portal.normalAt(pivot);
            double position = portal.signedDistance(pivot);
            if (Math.abs(position) < PLANE_MARGIN) {
                // Both faces share the same pivot. Keep the side the body came from, even when the
                // camera is behind the player or toggles perspective while standing on the plane.
                double side = previous == null ? position : portal.signedDistance(previous);
                if (side == 0) side = position;
                double stable = side < 0 ? -PLANE_MARGIN : PLANE_MARGIN;
                pivot = pivot.addScaled(normal, stable - position);
                position = stable;
            }
            if (firstPerson) {
                double weight = Math.min(1, (CAMERA_MARGIN - Math.abs(position)) / 0.1);
                // Both faces of a two-sided door must target the same optical center. Applying the blend
                // to the already adjusted eye would apply the camera correction twice.
                double original = portal.signedDistance(camera.eye());
                double target = original + weight * (position - original);
                eye = eye.addScaled(portal.normalAt(eye), target - portal.signedDistance(eye));
            }
        }
        return eye == camera.eye() ? camera : camera.at(eye);
    }

    private static boolean nearCamera(PortalSnapshot portal, Vec3D eye) {
        var bounds = portal.bounds();
        return eye.x() >= bounds.minX() - CAMERA_MARGIN && eye.x() <= bounds.maxX() + CAMERA_MARGIN
            && eye.y() >= bounds.minY() - CAMERA_MARGIN
            && eye.y() <= bounds.maxY() + CAMERA_MARGIN
            && eye.z() >= bounds.minZ() - CAMERA_MARGIN
            && eye.z() <= bounds.maxZ() + CAMERA_MARGIN;
    }

    public PortalSnapshot sample(Minecraft mc, PortalCamera camera, Collection<PortalSnapshot> nearby, float partial) {
        var player = mc.thePlayer;
        if (!PortalConfig.renderPortals || !PortalConfig.seamlessTravel
            || player != mc.renderViewEntity
            || player.isDead
            || player.isPlayerSleeping()
            || mc.gameSettings.debugCamEnable) {
            reset();
            return null;
        }
        int current = PortalHandoff.correction();
        if (correction != current || perspective != mc.gameSettings.thirdPersonView) {
            resetPrediction();
            correction = current;
            perspective = mc.gameSettings.thirdPersonView;
        }
        /*
         * Use the same interpolated passenger eye for every part of the transfer.
         */
        boolean mounted = player.ridingEntity != null || player.riddenByEntity != null;
        if (mounted) resetPrediction();
        Vec3D eye = camera.eye();
        awaiting = null;
        if (perspective != 0) {
            var head = pivot == null ? pivot(mc, partial) : pivot;
            if (!mounted) {
                predict(nearby, lastPoint, head);
                lastPoint = head;
                /*
                 * The head can reach the far side before S08. Keep the camera on its own side of this aperture.
                 */
                if (crossing != null) {
                    if (Double.isFinite(crossing.crossingFraction(eye, head, 0))) {
                        awaiting = crossing;
                        return null;
                    }
                    if (!crossing.isInFront(eye) && crossing.projectsInside(head)) return crossing;
                }
            }
            var face = first(nearby, head, eye, false);
            return face != null && PortalHandoff.denied(face.id()) ? null : face;
        }
        Vec3D previous = lastPoint;
        lastPoint = mounted ? null : eye;
        // A wall, floor or ceiling can stop the body before the optical center reaches the opening.
        // The server identifies the exact face and the collision-limited landing before S08 arrives.
        var pending = PortalHandoff.pendingFace();
        if (pending != null) {
            crossing = null;
            if (!pending.equals(PortalHandoff.terrainFace())) return null;
            for (var portal : nearby) {
                if (portal.hasFlag(PortalFlags.VISIBLE | PortalFlags.TELEPORTABLE)
                    && !portal.hasFlag(PortalFlags.MIRROR)
                    && !portal.hasFlag(PortalFlags.CLOSING)
                    && pending.equals(portal.id())) {
                    crossing = portal;
                    return portal;
                }
            }
            return null;
        }
        predict(nearby, previous, eye);
        return crossing;
    }

    private void predict(Collection<PortalSnapshot> nearby, Vec3D previous, Vec3D eye) {
        double step = previous == null ? Double.POSITIVE_INFINITY : previous.distanceSquaredTo(eye);
        if (step > MAX_STEP_SQUARED) {
            crossing = null;
            return;
        }
        if (crossing != null) {
            if (deadline - System.nanoTime() <= 0 || crossing.isInFront(eye)
                || crossing.hasFlag(PortalFlags.CLOSING)
                || !nearby.contains(crossing)
                || crossing.distanceTo(eye) > 16) crossing = null;
        } else if (step > 1.0e-12) {
            crossing = first(nearby, previous, eye, true);
            if (crossing != null) deadline = System.nanoTime() + PREDICTION_LIMIT;
        }
        if (crossing != null && PortalHandoff.denied(crossing.id())) crossing = null;
    }

    public PortalCamera destinationCamera(Minecraft client, PortalCamera camera, PortalSnapshot portal) {
        if (perspective != 0) return camera;
        var feet = PortalHandoff.pendingLanding(portal.id());
        if (feet == null) return camera;
        var player = client.thePlayer;
        double height = player.yOffset + player.getEyeHeight() - player.getDefaultEyeHeight();
        var observer = portal.warp()
            .inverse()
            .applyPoint(feet.add(0, height, 0));
        return observer.isFinite() ? camera.at(observer) : camera;
    }

    private static PortalSnapshot first(Collection<PortalSnapshot> nearby, Vec3D from, Vec3D to, boolean predicting) {
        return Traversal
            .firstCrossing(
                nearby,
                from,
                to,
                portal -> portal.hasFlag(PortalFlags.VISIBLE) && !portal.hasFlag(PortalFlags.MIRROR)
                    && !portal.hasFlag(PortalFlags.CLOSING)
                    && (!predicting || portal.hasFlag(PortalFlags.TELEPORTABLE)),
                0)
            .map(Traversal.Crossing::portal)
            .orElse(null);
    }
}
