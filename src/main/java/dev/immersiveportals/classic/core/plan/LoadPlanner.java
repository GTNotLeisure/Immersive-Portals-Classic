// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.plan;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import dev.immersiveportals.classic.core.geom.Rect2D;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Plane3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.core.portal.Traversal;

public class LoadPlanner {

    public static final double FULL_DETAIL_DISTANCE = 24;

    public record Settings(int maxDepth, int directRadiusCap, int indirectRadiusCap, int maxChunks,
        double nearDistanceBlocks, double nestedDistanceBlocks) {

        public Settings(int maxDepth, int directRadiusCap, int indirectRadiusCap, int maxChunks,
            double nearDistanceBlocks) {
            this(maxDepth, directRadiusCap, indirectRadiusCap, maxChunks, nearDistanceBlocks, 0);
        }

        public Settings(int maxDepth, int directRadiusCap, int indirectRadiusCap, int maxChunks) {
            this(maxDepth, directRadiusCap, indirectRadiusCap, maxChunks, 0.0);
        }

        public static Settings defaults() {
            return new Settings(3, 32, 8, 4096);
        }
    }

    public record Viewer(String dimension, Vec3D position, int viewDistanceChunks, double reachBlocks) {

        public Viewer(String dimension, Vec3D position, int viewDistanceChunks) {
            this(dimension, position, viewDistanceChunks, viewDistanceChunks * 16.0);
        }
    }

    public record Exit(String dimension, Vec3D center, int radius, int depth, Plane3D plane) {}

    private record Step(String dimension, Vec3D position, double reachBlocks, int depth, PortalSnapshot parent) {}

    private record Visit(UUID face, int depth, UUID parent) {}

    private LoadPlanner() {}

    /**
     * A player exactly on a two-sided plane must not release both views during the same tick.
     */
    public static boolean watches(PortalSnapshot portal, Vec3D eye) {
        return portal.faces(eye, Traversal.SURFACE_TOLERANCE);
    }

    public static LoadPlan plan(Viewer viewer, PortalSource source, Settings settings) {
        LoadPlan plan = new LoadPlan();
        visitExits(viewer, source, settings, exit -> {
            plan.addDisc(
                exit.dimension(),
                exit.center(),
                exit.radius(),
                exit.depth(),
                settings.maxChunks(),
                exit.plane());
            return plan.size() < settings.maxChunks();
        });
        return plan;
    }

    /** Discover exits in breadth-first order without materializing every chunk in every disc. */
    public static void visitExits(Viewer viewer, PortalSource source, Settings settings, Predicate<Exit> visit) {
        ArrayDeque<Step> queue = new ArrayDeque<>();
        Set<Visit> visited = new HashSet<>();
        queue.add(new Step(viewer.dimension(), viewer.position(), viewer.reachBlocks(), 0, null));

        while (!queue.isEmpty()) {
            Step step = queue.poll();
            if (step.depth >= settings.maxDepth()) {
                continue;
            }
            Box3D area = Box3D.around(step.position, step.reachBlocks, step.reachBlocks, step.reachBlocks);
            List<PortalSnapshot> portals = new ArrayList<>(source.portalsIn(step.dimension, area));
            portals.sort(Comparator.comparingDouble(p -> p.distanceTo(step.position)));
            for (PortalSnapshot p : portals) {
                if (!(p.hasFlag(PortalFlags.VISIBLE) || p.hasFlag(PortalFlags.TELEPORTABLE))) {
                    continue;
                }
                double dist = p.distanceTo(step.position);
                double remaining = step.reachBlocks - dist;
                if (remaining < 0) {
                    continue;
                }
                if (step.parent == null ? !watches(p, step.position)
                    : !p.faces(step.position, 0) || ViewPlanner.isBackOf(p, step.parent)) {
                    continue;
                }
                if (!visited.add(new Visit(p.id(), step.depth, step.parent == null ? null : step.parent.id()))) {
                    continue;
                }
                int capChunks = step.depth == 0 ? settings.directRadiusCap() : settings.indirectRadiusCap();
                boolean near = step.depth == 0 && dist <= settings.nearDistanceBlocks();
                double cap = capChunks * 16.0;
                double reach = Math.min(
                    cap,
                    remaining * p.warp()
                        .scale());
                Vec3D virtualViewer = p.warp()
                    .applyPoint(step.position);
                Vec3D focus = streamingFocus(p, virtualViewer);
                // Approaching a portal must not consume the destination's view distance.
                int radiusChunks = near ? capChunks : Math.max(1, (int) Math.ceil(reach / 16.0));
                var plane = p.curved() ? null
                    : p.warp()
                        .applyPlane(
                            p.plane()
                                .flipped());
                if (!visit.test(new Exit(p.targetDimension(), focus, radiusChunks, step.depth + 1, plane))) return;
                if (step.depth + 1 < settings.maxDepth()) {
                    // The client looks for child apertures around the transformed eye. Its search distance
                    // is independent of how many destination columns this particular exit can subscribe to.
                    double search = settings.nestedDistanceBlocks() > 0 ? settings.nestedDistanceBlocks() : reach;
                    queue.add(new Step(p.targetDimension(), virtualViewer, search, step.depth + 1, p));
                }
            }
        }
    }

    public static Vec3D streamingFocus(PortalSnapshot portal, Vec3D eyeInTarget) {
        var exit = closestExitPoint(portal, eyeInTarget);
        var warp = portal.warp();
        var normal = portal.curved() ? portal.normalAt(
            warp.inverse()
                .applyPoint(exit))
            : portal.plane()
                .normal();
        return sectionFocus(
            exit,
            warp.applyDirection(normal)
                .negate());
    }

    /*
     * At a section boundary, warm the side the viewer can enter. Keep the actual surface and camera unchanged.
     */
    public static Vec3D sectionFocus(Vec3D point, Vec3D outward) {
        double x = sectionCoordinate(point.x(), outward.x());
        double y = sectionCoordinate(point.y(), outward.y());
        double z = sectionCoordinate(point.z(), outward.z());
        return x == point.x() && y == point.y() && z == point.z() ? point : new Vec3D(x, y, z);
    }

    private static double sectionCoordinate(double coordinate, double direction) {
        double boundary = Math.rint(coordinate / 16) * 16;
        if (Math.abs(coordinate - boundary) > 1e-7 || Math.abs(direction) < 1e-7) return coordinate;
        return direction < 0 ? boundary - 1e-7 : boundary;
    }

    public static Vec3D closestExitPoint(PortalSnapshot p, Vec3D point) {
        if (p.curved()) {
            var local = p.surfaceLocal(
                p.warp()
                    .inverse()
                    .applyPoint(point));
            var bounds = p.shape()
                .bounds();
            return p.warp()
                .applyPoint(
                    p.surfacePoint(
                        clamp(local.x(), bounds.minU(), bounds.maxU()),
                        clamp(local.y(), bounds.minV(), bounds.maxV())));
        }
        Frame3D exit = p.warp()
            .applyFrame(p.frame());
        double s = p.warp()
            .scale();
        Rect2D r = p.shape()
            .bounds();
        Vec3D local = exit.toLocal(point);
        double u = clamp(local.x(), r.minU() * s, r.maxU() * s);
        double v = clamp(local.y(), r.minV() * s, r.maxV() * s);
        return exit.toWorld(u, v, 0);
    }

    private static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (Math.min(v, hi));
    }
}
