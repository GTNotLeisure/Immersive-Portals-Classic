package dev.immersiveportals.classic.travel;

import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentMap;

import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraftforge.common.DimensionManager;

import com.google.common.collect.MapMaker;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.core.geom.AnnulusShape;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.geom.PenShape;
import dev.immersiveportals.classic.core.geom.PolygonShape;
import dev.immersiveportals.classic.core.geom.RectShape;
import dev.immersiveportals.classic.core.geom.RectUnionShape;
import dev.immersiveportals.classic.core.geom.Shape2D;
import dev.immersiveportals.classic.core.math.Plane3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.BlockPassage;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public record PortalContact(double fraction, Vec3D anchor, boolean boundary, Vec3D hit) {

    // GTNH's collision solver leaves a 1e-6 block gap, plus rounding from the entity's float width.
    private static final double WALL_EPSILON = 1.0e-5;
    private static final double FLAT = 0.99999;
    private static final double SURFACE_GAP = 0.25;
    private static final ConcurrentMap<Shape2D, Area> OUTLINES = new MapMaker().weakKeys()
        .makeMap();

    public PortalContact(double fraction, Vec3D anchor, boolean boundary) {
        this(fraction, anchor, boundary, anchor);
    }

    public static boolean horizontal(Vec3D normal) {
        return Math.abs(normal.y()) >= FLAT;
    }

    /** A shared edge must select the same face regardless of index insertion order or the traveller type. */
    public static boolean precedes(PortalFace candidate, double fraction, PortalFace chosen, double nearest) {
        if (!Double.isFinite(fraction)) return false;
        if (chosen == null || fraction < nearest - 1e-10) return true;
        if (fraction > nearest + 1e-10) return false;
        int group = candidate.group()
            .id()
            .compareTo(
                chosen.group()
                    .id());
        return group < 0 || group == 0 && candidate.role()
            .ordinal()
            < chosen.role()
                .ordinal();
    }

    private static double eyeFraction(Entity entity, PortalSnapshot portal, Vec3D from, Vec3D to) {
        double fraction = portal.crossingFraction(from, to, 0);
        if (!Double.isFinite(fraction) && !portal.curved()
            && !PortalProjectiles.flight(entity)
            && !horizontal(
                portal.plane()
                    .normal())
            && Math.abs(portal.signedDistance(from)) <= 1e-9
            && portal.signedDistance(to) < -1e-9
            && portal.projectsInside(from)) return 0;
        return fraction;
    }

    public static PortalContact first(Entity entity, PortalSnapshot portal, Vec3D from, Vec3D to) {
        double fraction = eyeFraction(entity, portal, from, to);
        PortalContact eye = null;
        if (Double.isFinite(fraction)) {
            // A fast chord may end outside a cylinder. Its first surface normal belongs to the hit, not the endpoint.
            var hit = from.lerp(to, fraction);
            if (portal.shape() instanceof FramelessShape shape && shape.mounted()
                && !PortalProjectiles.flight(entity)) {
                var middle = hit.add(0, entity.height * .5 - entity.yOffset - entity.getEyeHeight(), 0);
                if (!fits(entity, portal, middle, portal.normalAt(hit), false)) return null;
            }
            eye = new PortalContact(fraction, to, false, hit);
        }
        boolean endFloor = portal.hasFlag(PortalFlags.FRAME_BOUND | PortalFlags.END_FRAME);
        if (PortalProjectiles.flight(entity) || !portal.hasFlag(PortalFlags.CROSS_COLLISION)
            || !endFloor && !portal.isInFront(from)) return eye;
        var normal = portal.normalAt(eye == null ? to : eye.hit());
        if (!horizontal(normal)) {
            if (portal.shape() instanceof FramelessShape shape && !shape.mounted()) return eye;
            return eye != null ? eye : wall(entity, portal, from, to, normal);
        }
        double vertical = normal.y();
        double offset = (vertical > 0 ? 0 : entity.height) - entity.yOffset - entity.getEyeHeight();
        Vec3D start = from.add(0, offset, 0);
        Vec3D end = to.add(0, offset, 0);
        boolean frameless = portal.shape() instanceof FramelessShape;
        fraction = bodyFraction(portal, start, end, true);
        if (Double.isFinite(fraction) && (eye == null || fraction < eye.fraction())
            && (portal.signedDistance(start) > WALL_EPSILON || portal.signedDistance(end) < -WALL_EPSILON)) {
            Vec3D contact = start.lerp(end, fraction);
            var atHit = portal.normalAt(contact);
            contact = contact.addScaled(atHit, -portal.signedDistance(contact));
            if (horizontal(atHit) && Math.signum(atHit.y()) == Math.signum(vertical)
                && floorFits(entity, portal, contact, atHit)
                && (frameless ? backed(entity, entity.worldObj, contact, atHit)
                    : endFloor || obstructed(entity, entity.worldObj, contact, atHit))) {
                return new PortalContact(fraction, end, true, contact);
            }
        }
        if (eye != null || endFloor) return eye;
        if (vertical > 0 && entity.onGround || frameless && vertical < 0 && entity.isCollidedVertically) {
            // Moving onto an opening while pressed to the floor or ceiling can leave Y unchanged.
            double distance = portal.signedDistance(end);
            boolean touching = frameless ? Math.abs(distance) <= WALL_EPSILON
                : distance <= WALL_EPSILON && distance >= -SURFACE_GAP;
            if (touching && portal.projectsInside(end) && floorFits(entity, portal, end, normal)) {
                var contact = end.addScaled(normal, -distance);
                if (frameless ? backed(entity, entity.worldObj, contact, normal)
                    : obstructed(entity, entity.worldObj, contact, normal))
                    return new PortalContact(1, end, true, contact);
            }
        }
        return null;
    }

    private static double bodyFraction(PortalSnapshot portal, Vec3D start, Vec3D end, boolean level) {
        if (level && Math.abs(portal.signedDistance(start)) <= WALL_EPSILON
            && portal.signedDistance(end) < -WALL_EPSILON
            && portal.projectsInside(start)) return 0;
        return portal.crossingFraction(start, end, WALL_EPSILON);
    }

    /*
     * The two halves of an admitted floor traveller share the same centre until the centre changes sides.
     */
    protected static PortalContact floorCenter(Entity entity, PortalSnapshot portal, Vec3D start, Vec3D end) {
        double fraction = portal.crossingFraction(start, end, 0);
        if (!Double.isFinite(fraction)) {
            if (Math.abs(portal.signedDistance(start)) > 1e-9 || portal.signedDistance(end) >= -1e-9) return null;
            fraction = 0;
        }
        var hit = start.lerp(end, fraction);
        return fitsEntry(entity, portal, hit) ? new PortalContact(fraction, end, false, hit) : null;
    }

    public static boolean axialWall(Vec3D normal) {
        return Math.abs(normal.y()) <= 1.0e-9 && (Math.abs(normal.x()) <= 1.0e-9 || Math.abs(normal.z()) <= 1.0e-9);
    }

    /**
     * Finds a second entrance while moving out of the first. A backed face is reached by the leading
     * side of the body before the eye ray, exactly where the block sweep would otherwise stop it.
     */
    public static double approaching(Entity entity, World world, PortalSnapshot portal, Vec3D position, Vec3D delta) {
        var eye = position.add(0, PortalProjectiles.referenceHeight(entity), 0);
        double eyeHit = eyeFraction(entity, portal, eye, eye.add(delta));
        if (PortalProjectiles.flight(entity) || !portal.hasFlag(PortalFlags.CROSS_COLLISION)) return eyeHit;
        var center = position.add(0, entity.height * .5 - entity.yOffset, 0);
        var normal = portal.normalAt(center);
        boolean level = horizontal(normal);
        if (!wallShape(portal)
            || !level && (!axialWall(normal) || portal.shape() instanceof FramelessShape shape && !shape.mounted()))
            return eyeHit;
        var edge = center.addScaled(normal, -.5 * (level ? entity.height : entity.width));
        boolean endFloor = level && portal.hasFlag(PortalFlags.FRAME_BOUND | PortalFlags.END_FRAME);
        double fraction = bodyFraction(portal, edge, edge.add(delta), level);
        if (!Double.isFinite(fraction) || eyeHit <= fraction) return eyeHit;
        var point = edge.addScaled(delta, fraction);
        if (!normal.approxEquals(portal.normalAt(point), WALL_EPSILON)) return eyeHit;
        if (level) {
            if (!floorFits(entity, portal, point, normal)) return eyeHit;
            boolean solid = endFloor || (portal.shape() instanceof FramelessShape ? backed(entity, world, point, normal)
                : obstructed(entity, world, point, normal));
            return solid ? fraction : eyeHit;
        }
        double depth = Math.max(2 * WALL_EPSILON, Math.min(SURFACE_GAP, entity.width * .5));
        return fits(entity, portal, point, normal, false) && backed(entity, world, point, normal, depth) ? fraction
            : eyeHit;
    }

    private static boolean floorFits(Entity entity, PortalSnapshot portal, Vec3D contact, Vec3D normal) {
        return portal.shape() instanceof RectShape || !wallShape(portal)
            || fits(entity, portal, contact, normal, false);
    }

    private static boolean wallShape(PortalSnapshot portal) {
        return portal.shape() instanceof RectShape || portal.shape() instanceof AnnulusShape
            || portal.shape() instanceof FramelessShape
            || portal.shape() instanceof PenShape
            || portal.shape() instanceof PolygonShape
            || portal.shape() instanceof RectUnionShape
            || portal.curved();
    }

    private static PortalContact wall(Entity entity, PortalSnapshot portal, Vec3D from, Vec3D to, Vec3D normal) {
        if (!wallShape(portal) || !axialWall(normal)) return null;
        double half = entity.width * 0.5;
        double gap = portal.signedDistance(to) - half;
        if (gap > PortalSnapshot.WALL_INSET + WALL_EPSILON || gap < -Math.min(.5, half)) return null;
        double inset = Math.abs(gap) > WALL_EPSILON ? gap : 0;
        double middle = entity.height * 0.5 - entity.yOffset - entity.getEyeHeight();
        var start = from.add(0, middle, 0)
            .addScaled(normal, -half - inset);
        var end = to.add(0, middle, 0)
            .addScaled(normal, -half - gap);
        double before = portal.signedDistance(from) - half - inset;
        if (before <= WALL_EPSILON) {
            if (Math.abs(before) > WALL_EPSILON || !portal.projectsInside(end)
                || !fits(entity, portal, end, normal, false)
                || portal.projectsInside(start) && fits(entity, portal, start, normal, false)
                || !wallContact(entity, portal, end, normal, inset)) return null;
            return new PortalContact(1, end, true, end);
        }
        double fraction = portal.crossingFraction(start, end, WALL_EPSILON);
        if (!Double.isFinite(fraction) || !fits(entity, portal, end, normal, false)
            || !wallContact(entity, portal, end, normal, inset)) return null;
        var hit = start.lerp(end, fraction);
        if (!portal.normalAt(hit)
            .approxEquals(normal, WALL_EPSILON)) return null;
        return new PortalContact(fraction, end, true, hit);
    }

    /*
     * The server receives a player's already shortened step. Its own horizontal collision flag can stay false.
     */
    private static boolean wallContact(Entity entity, PortalSnapshot portal, Vec3D end, Vec3D normal, double gap) {
        var support = gap == 0 ? end : end.addScaled(normal, gap);
        return backed(entity, entity.worldObj, support, normal, 2 * WALL_EPSILON, gap > 0 ? portal.plane() : null);
    }

    /**
     * A floor-to-wall turn changes which side of the upright body spans the height of the opening.
     */
    public static Vec3D alignWall(Entity entity, PortalSnapshot portal, Vec3D position, Vec3D outward) {
        if (!(portal.shape() instanceof FramelessShape shape) || !shape.exitMounted() || !axialWall(outward))
            return position;
        var center = position.add(0, entity.height * .5 - entity.yOffset, 0);
        if (fits(entity, portal, center, outward, true)) return position;
        var reverse = portal.warp()
            .inverse();
        var step = reverse.applyVector(Vec3D.UNIT_Y);
        double dx = step.dot(
            portal.frame()
                .axisU())
            / shape.radiusU();
        double dy = step.dot(
            portal.frame()
                .axisV())
            / shape.radiusV();
        double length = dx * dx + dy * dy;
        if (!(length > 0)) return position;
        var right = new Vec3D(-outward.z(), 0, outward.x());
        double seat = PortalRelations.seatDepth(entity);
        double min = Double.NEGATIVE_INFINITY, max = Double.POSITIVE_INFINITY;
        // Each corner admits one interval of vertical shifts. Intersect all four with the flat sill.
        for (int i = 0; i < 4; i++) {
            var corner = center.addScaled(right, (i & 1) == 0 ? -entity.width * .5 : entity.width * .5)
                .add(0, i < 2 ? seat - entity.height * .5 : entity.height * .5, 0);
            var point = portal.surfaceLocal(reverse.applyPoint(corner));
            double x = (point.x() - shape.bounds()
                .centerU()) / shape.radiusU();
            double y = (point.y() - shape.bounds()
                .centerV()) / shape.radiusV();
            double closest = -(x * dx + y * dy) / length;
            double u = x + closest * dx, v = y + closest * dy;
            double extent = FramelessShape.ADMISSION * FramelessShape.ADMISSION - u * u - v * v;
            if (extent < 0) return position;
            double half = Math.sqrt(extent / length);
            min = Math.max(min, closest - half);
            max = Math.min(max, closest + half);
            double bottom = shape.bottom() / shape.radiusV() - y;
            if (dy > 1e-12) min = Math.max(min, bottom / dy);
            else if (dy < -1e-12) max = Math.min(max, bottom / dy);
            else if (bottom > 0) return position;
            if (min > max) return position;
        }
        return position.add(0, Math.max(min, Math.min(0, max)), 0);
    }

    /**
     * Minimum normal displacement that keeps the occupied part of a seat or vehicle outside the backing.
     */
    public static double clearance(Entity entity, PortalSnapshot portal, Vec3D position, Vec3D outward) {
        double seat = PortalRelations.seatDepth(entity);
        var center = position.add(0, (entity.height + seat) * .5 - entity.yOffset, 0);
        double reach = (Math.abs(outward.x()) + Math.abs(outward.z())) * entity.width * .5
            + Math.abs(outward.y()) * (entity.height - seat) * .5;
        double depth = center.sub(portal.exitOrigin())
            .dot(outward);
        return Math.max(0, reach + WALL_EPSILON - depth);
    }

    public static boolean fitsEntry(Entity entity, PortalSnapshot portal, Vec3D center) {
        return portal.projectsInside(center) && wallShape(portal)
            && fits(entity, portal, center, portal.normalAt(center), false);
    }

    /**
     * The whole swept silhouette must fit, including a hole between two valid end poses.
     */
    public static boolean fitsWallStep(Entity entity, PortalSnapshot portal, Vec3D center, Vec3D step) {
        var normal = portal.frame()
            .normal();
        if (portal.curved()) return false;
        if (horizontal(normal)) {
            double x = Math.max(0, (entity.width + Math.abs(step.x())) * .5 - WALL_EPSILON);
            double z = Math.max(0, (entity.width + Math.abs(step.z())) * .5 - WALL_EPSILON);
            return fitsRectangle(portal, center.addScaled(step, .5), Vec3D.UNIT_X, Vec3D.UNIT_Z, x, z, false);
        }
        if (!axialWall(normal)) return false;
        var right = new Vec3D(-normal.z(), 0, normal.x());
        double u = Math.max(0, (entity.width + Math.abs(step.dot(right))) * .5 - WALL_EPSILON);
        double v = Math.max(0, (entity.height + Math.abs(step.y())) * .5 - WALL_EPSILON);
        return fitsRectangle(portal, center.addScaled(step, .5), right, Vec3D.UNIT_Y, u, v, false);
    }

    public static boolean fitsWallExit(Entity entity, PortalSnapshot portal, Vec3D position, Vec3D outward) {
        if (!axialWall(outward) && !horizontal(outward) || portal.curved()) return false;
        var center = position.add(0, entity.height * .5 - entity.yOffset, 0);
        return fits(entity, portal, center, outward, true);
    }

    public static boolean fitsExit(Entity entity, PortalSnapshot portal, Vec3D position) {
        if (!(portal.shape() instanceof FramelessShape shape) || !shape.exitMounted()) return true;
        var outward = portal.warp()
            .applyDirection(
                portal.frame()
                    .normal())
            .negate();
        if (!horizontal(outward) && !axialWall(outward)) return true;
        var center = position.add(0, entity.height * .5 - entity.yOffset, 0);
        return fits(entity, portal, center, outward, true);
    }

    /**
     * Keep ordinary free-standing and tilted exits at the exact carried position.
     */
    public static Vec3D clearWall(Entity entity, PortalSnapshot portal, Vec3D position, Vec3D outward) {
        if (!wallShape(portal) || !axialWall(outward)
            || portal.shape() instanceof FramelessShape shape && !shape.exitMounted()) return position;
        var center = position.add(0, entity.height * 0.5 - entity.yOffset, 0);
        double depth;
        if (portal.curved()) {
            var source = portal.warp()
                .inverse()
                .applyPoint(center);
            var localOutward = portal.warp()
                .applyDirection(portal.normalAt(source))
                .negate();
            if (!localOutward.approxEquals(outward, WALL_EPSILON)) return position;
            depth = -portal.signedDistance(source) * portal.warp()
                .scale();
        } else depth = center.sub(portal.exitOrigin())
            .dot(outward);
        double required = entity.width * 0.5 + WALL_EPSILON;
        if (depth >= required) return position;
        var atPlane = center.addScaled(outward, -depth);
        if (!fits(entity, portal, atPlane, outward, true)) return position;
        return clearBacking(entity, portal, position, new Plane3D(atPlane, outward));
    }

    /**
     * Only the occupied depth of an actual backing can justify a correction. Keep front obstacles in the sweep.
     */
    public static Vec3D clearBacking(Entity entity, PortalSnapshot portal, Vec3D position, Plane3D plane) {
        var outward = plane.normal();
        double seat = PortalRelations.seatDepth(entity);
        var center = position.add(0, (entity.height + seat) * .5 - entity.yOffset, 0);
        double reach = projectedRadius(outward, entity.width * .5, (entity.height - seat) * .5);
        double missing = reach - plane.signedDistance(center);
        if (missing <= 0) return position;
        var world = DimensionManager.getWorld(Integer.parseInt(portal.targetDimension()));
        if (world == null) return position;
        double depth = PortalCollision.backingDepth(entity, world, position, plane);
        if (depth > 1e-9 || !Double.isFinite(depth)) return position;
        return position.addScaled(outward, Math.max(0, missing + depth + WALL_EPSILON));
    }

    private static boolean fits(Entity entity, PortalSnapshot portal, Vec3D center, Vec3D normal, boolean exit) {
        if (!exit && !portal.curved() && !horizontal(normal) && !axialWall(normal))
            return fitsTilted(entity, portal, center, normal);
        var right = horizontal(normal) ? Vec3D.UNIT_X : new Vec3D(-normal.z(), 0, normal.x());
        var up = horizontal(normal) ? Vec3D.UNIT_Z : Vec3D.UNIT_Y;
        double u = Math.max(0, entity.width * 0.5 - WALL_EPSILON);
        double seat = horizontal(normal) ? 0 : PortalRelations.seatDepth(entity);
        if (seat > 0) center = center.add(0, seat * .5, 0);
        double v = horizontal(normal) ? u : Math.max(0, (entity.height - seat) * 0.5 - WALL_EPSILON);
        return fitsRectangle(portal, center, right, up, u, v, exit);
    }

    private static boolean fitsRectangle(PortalSnapshot portal, Vec3D center, Vec3D right, Vec3D up, double u, double v,
        boolean exit) {
        var reverse = exit ? portal.warp()
            .inverse() : null;
        if (portal.shape() instanceof RectShape rect) {
            var origin = exit ? reverse.applyVector(center.sub(portal.exitOrigin()))
                : center.sub(
                    portal.frame()
                        .origin());
            var across = exit ? reverse.applyVector(right) : right;
            var along = exit ? reverse.applyVector(up) : up;
            var axisU = portal.frame()
                .axisU();
            var axisV = portal.frame()
                .axisV();
            double x = origin.dot(axisU), y = origin.dot(axisV);
            double dx = Math.abs(across.dot(axisU)) * u + Math.abs(along.dot(axisU)) * v;
            double dy = Math.abs(across.dot(axisV)) * u + Math.abs(along.dot(axisV)) * v;
            return rect.contains(x - dx, y - dy) && rect.contains(x + dx, y + dy);
        }
        if (portal.shape() instanceof PenShape || portal.shape() instanceof PolygonShape
            || portal.shape() instanceof RectUnionShape) {
            // Work near the frame origin. Transforming each world corner separately can open a false seam far out.
            var origin = exit ? reverse.applyVector(center.sub(portal.exitOrigin()))
                : center.sub(
                    portal.frame()
                        .origin());
            var across = (exit ? reverse.applyVector(right) : right).mul(u);
            var along = (exit ? reverse.applyVector(up) : up).mul(v);
            var body = needsOutline(portal.shape()) ? new Path2D.Double() : null;
            for (int i = 0; i < 4; i++) {
                var point = origin.addScaled(across, i == 0 || i == 3 ? -1 : 1)
                    .addScaled(along, i < 2 ? -1 : 1);
                double x = point.dot(
                    portal.frame()
                        .axisU()),
                    y = point.dot(
                        portal.frame()
                            .axisV());
                if (!portal.shape()
                    .contains(x, y)) return false;
                if (body == null) continue;
                if (i == 0) body.moveTo(x, y);
                else body.lineTo(x, y);
            }
            return covered(portal.shape(), body);
        }
        var corners = portal.shape() instanceof AnnulusShape || portal.curved() ? new Vec3D[4] : null;
        for (int i = 0; i < 4; i++) {
            var point = center.addScaled(right, i == 0 || i == 3 ? -u : u)
                .addScaled(up, i < 2 ? -v : v);
            if (exit) point = reverse.applyPoint(point);
            if (!portal.projectsInside(point)) return false;
            if (corners != null) corners[i] = point;
        }
        if (portal.shape() instanceof AnnulusShape ring) {
            var bounds = ring.bounds();
            var origin = portal.surfacePoint(bounds.centerU(), bounds.centerV());
            var delta = (exit ? portal.warp()
                .applyPoint(origin) : origin).sub(center);
            if (Math.abs(delta.dot(right)) <= u && Math.abs(delta.dot(up)) <= v) return false;
            // Four corners suffice for the outer ellipse. Test every edge's nearest point to the inner ellipse.
            for (int i = 0; i < 4; i++) {
                var a = portal.surfaceLocal(corners[i]);
                var b = portal.surfaceLocal(corners[(i + 1) & 3]);
                if (!ringEdge(ring, a.x(), a.y(), b.x(), b.y())) return false;
            }
        } else if (portal.curved()) {
            // A partial arc can leave a gap between two otherwise valid corners across the angle seam.
            for (int i = 0; i < 4; i++) {
                var a = corners[i];
                var b = corners[(i + 1) & 3];
                double middle = portal.shape()
                    .bounds()
                    .centerU();
                double x = portal.frame()
                    .toLocal(a)
                    .x() - middle;
                double y = portal.frame()
                    .toLocal(b)
                    .x() - middle;
                if (x * y < 0 && !portal.projectsInside(a.lerp(b, x / (x - y)))) return false;
            }
        }
        return true;
    }

    private static boolean needsOutline(Shape2D shape) {
        return shape instanceof PenShape || shape instanceof PolygonShape polygon && !polygon.isConvex()
            || shape instanceof RectUnionShape union && !union.isRectangular();
    }

    private static boolean covered(Shape2D shape, Path2D body) {
        if (body == null) return true;
        body.closePath();
        var uncovered = new Area(body);
        uncovered.subtract(OUTLINES.computeIfAbsent(shape, BlockPassage::outline));
        return uncovered.isEmpty();
    }

    private static boolean fitsTilted(Entity entity, PortalSnapshot portal, Vec3D center, Vec3D normal) {
        double half = Math.max(0, entity.width * .5 - WALL_EPSILON);
        double seat = PortalRelations.seatDepth(entity);
        double height = Math.max(0, (entity.height - seat) * .5 - WALL_EPSILON);
        var frame = portal.frame();
        var local = frame.toLocal(center.add(0, seat * .5, 0));
        if (portal.shape() instanceof RectShape rect) {
            double u = projectedRadius(frame.axisU(), half, height);
            double v = projectedRadius(frame.axisV(), half, height);
            return rect.contains(local.x() - u, local.y() - v) && rect.contains(local.x() + u, local.y() + v);
        }
        // Orthogonal projection of an upright box is a hexagon. The two opposite support vertices are interior.
        int front = (normal.x() > 0 ? 1 : 0) | (normal.y() > 0 ? 2 : 0) | (normal.z() > 0 ? 4 : 0);
        var ring = portal.shape() instanceof AnnulusShape shape ? shape : null;
        var path = ring != null || needsOutline(portal.shape()) ? new Path2D.Double() : null;
        double firstX = 0, firstY = 0, lastX = 0, lastY = 0;
        for (int i = 0; i < 6; i++) {
            int corner = front ^ switch (i) {
                case 0 -> 1;
                case 1 -> 3;
                case 2 -> 2;
                case 3 -> 6;
                case 4 -> 4;
                default -> 5;
            };
            var offset = new Vec3D(
                (corner & 1) == 0 ? -half : half,
                (corner & 2) == 0 ? -height : height,
                (corner & 4) == 0 ? -half : half);
            double x = local.x() + offset.dot(frame.axisU());
            double y = local.y() + offset.dot(frame.axisV());
            if (!portal.shape()
                .contains(x, y)) return false;
            if (path == null) continue;
            if (i == 0) {
                firstX = x;
                firstY = y;
                path.moveTo(x, y);
            } else {
                if (ring != null && !ringEdge(ring, lastX, lastY, x, y)) return false;
                path.lineTo(x, y);
            }
            lastX = x;
            lastY = y;
        }
        if (ring == null) return covered(portal.shape(), path);
        path.closePath();
        return !path.contains(
            ring.bounds()
                .centerU(),
            ring.bounds()
                .centerV())
            && ringEdge(ring, lastX, lastY, firstX, firstY);
    }

    private static double projectedRadius(Vec3D axis, double half, double height) {
        return (Math.abs(axis.x()) + Math.abs(axis.z())) * half + Math.abs(axis.y()) * height;
    }

    private static boolean ringEdge(AnnulusShape ring, double ax, double ay, double bx, double by) {
        var bounds = ring.bounds();
        double x = (ax - bounds.centerU()) / bounds.width();
        double y = (ay - bounds.centerV()) / bounds.height();
        double dx = (bx - ax) / bounds.width();
        double dy = (by - ay) / bounds.height();
        double length = dx * dx + dy * dy;
        if (length == 0) return true;
        double at = -(x * dx + y * dy) / length;
        return at <= 0 || at >= 1 || ring.contains(ax + at * (bx - ax), ay + at * (by - ay));
    }

    /**
     * Query only blocks immediately behind the opening. A floor, adjacent entity or distant wall cannot count.
     */
    private static boolean backed(Entity entity, World world, Vec3D point, Vec3D normal) {
        return backed(entity, world, point, normal, 2 * WALL_EPSILON);
    }

    private static boolean backed(Entity entity, World world, Vec3D point, Vec3D normal, double depth) {
        return backed(entity, world, point, normal, depth, null);
    }

    private static boolean backed(Entity entity, World world, Vec3D point, Vec3D normal, double depth, Plane3D lip) {
        if (entity.width <= WALL_EPSILON * 2 || entity.height <= WALL_EPSILON * 2
            || entity.width > 32
            || entity.height > 64) return false;
        var center = point.addScaled(normal, -WALL_EPSILON - depth * .5);
        double half = entity.width * 0.5 - WALL_EPSILON;
        double x = Math.abs(normal.x()) > 0.5 ? depth * .5 : half;
        double y = horizontal(normal) ? depth * .5 : entity.height * 0.5 - WALL_EPSILON;
        double z = Math.abs(normal.z()) > 0.5 ? depth * .5 : half;
        var slice = AxisAlignedBB.getBoundingBox(
            center.x() - x,
            center.y() - y,
            center.z() - z,
            center.x() + x,
            center.y() + y,
            center.z() + z);
        var collisions = new ArrayList<AxisAlignedBB>();
        for (int i = MathHelper.floor_double(slice.minX); i <= MathHelper.floor_double(slice.maxX); i++) {
            // Fences and walls can extend into the sampled slice from one cell below.
            int low = Math.max(0, MathHelper.floor_double(slice.minY) - 1);
            int high = Math.min(world.getHeight() - 1, MathHelper.floor_double(slice.maxY));
            for (int j = low; j <= high; j++) {
                for (int k = MathHelper.floor_double(slice.minZ); k <= MathHelper.floor_double(slice.maxZ); k++) {
                    if (!world.blockExists(i, j, k)) return false;
                    var block = world.getBlock(i, j, k);
                    if (block == Blocks.air) continue;
                    if (!PortalCollision.addBlockBoxes(block, world, i, j, k, slice, collisions, entity)) return false;
                    if (lip == null && !collisions.isEmpty()) return true;
                    for (var obstacle : collisions) if (PortalSweep.inset(obstacle, lip)) return true;
                    collisions.clear();
                }
            }
        }
        return false;
    }

    private static boolean obstructed(Entity entity, World world, Vec3D point, Vec3D normal) {
        if (backed(entity, world, point, normal, SURFACE_GAP)) return true;
        int bx = MathHelper.floor_double(point.x());
        int by = MathHelper.floor_double(point.y() - Math.copySign(.5, normal.y()));
        int bz = MathHelper.floor_double(point.z());
        if (by >= 0 && world.blockExists(bx, by, bz)) {
            var block = world.getBlock(bx, by, bz);
            if (block.getMaterial()
                .isLiquid() || block == Blocks.fire) return true;
        }
        return false;
    }
}
