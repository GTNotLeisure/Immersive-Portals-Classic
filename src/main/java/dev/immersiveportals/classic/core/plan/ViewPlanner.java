// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.plan;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.Predicate;
import java.util.function.ToDoubleBiFunction;

import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class ViewPlanner {

    private static final Comparator<Node> ORDER = Comparator.comparingDouble(Node::priority)
        .reversed()
        .thenComparingInt(Node::depth)
        .thenComparing(node -> node.portal.id());

    public enum Quality {
        FULL,
        REDUCED,
        DEFERRED
    }

    public record Settings(int maxDepth, int maxViews, double maxDistance, double nestedDistance, double reducedBelow,
        double deferBelow) {

        public static Settings defaults() {
            return new Settings(5, 24, 256, 128, 0.02, 0.0015);
        }
    }

    public static class Node {

        private final PortalSnapshot portal;
        private final int depth;
        private final Vec3D eyeInTarget;
        private final ViewCone cone;
        private final double priority;
        private Quality quality;
        private final List<Node> children = new ArrayList<>();
        private final Node parent;

        private Node(PortalSnapshot portal, int depth, Vec3D eyeInTarget, ViewCone cone, double priority, Node parent) {
            this.portal = portal;
            this.depth = depth;
            this.eyeInTarget = eyeInTarget;
            this.cone = cone;
            this.priority = priority;
            this.parent = parent;
        }

        public PortalSnapshot portal() {
            return portal;
        }

        public int depth() {
            return depth;
        }

        public Vec3D eyeInTarget() {
            return eyeInTarget;
        }

        public ViewCone cone() {
            return cone;
        }

        public double priority() {
            return priority;
        }

        public Quality quality() {
            return quality;
        }

        public List<Node> children() {
            return children;
        }

        public Node parent() {
            return parent;
        }
    }

    public record Plan(List<Node> roots, int viewCount, int culledCount) {

        public static final Plan EMPTY = new Plan(List.of(), 0, 0);
    }

    private ViewPlanner() {}

    public static Plan crossing(PortalSnapshot portal, Vec3D eye) {
        var node = new Node(
            portal,
            1,
            portal.warp()
                .applyPoint(eye),
            ViewCone.UNBOUNDED,
            2 * Math.PI,
            null);
        node.quality = Quality.FULL;
        return new Plan(List.of(node), 1, 0);
    }

    /**
     * While the eye has crossed ahead of the player, keep the same nested budget and reverse-face exclusions.
     */
    public static Plan crossing(PortalSnapshot portal, Vec3D eye, PortalSource source, Settings settings) {
        return crossing(portal, eye, source, settings, null);
    }

    public static Plan crossing(PortalSnapshot portal, Vec3D eye, PortalSource source, Settings settings,
        ToDoubleBiFunction<Node, PortalSnapshot> coverage) {
        if (settings.maxDepth() <= 0 || settings.maxViews() <= 0) return Plan.EMPTY;
        var root = crossing(portal, eye);
        if (settings.maxDepth() == 1 || settings.maxViews() == 1) return root;
        var queue = new PriorityQueue<>(ORDER);
        queue.add(
            root.roots()
                .get(0));
        return expand(queue, source, settings, candidate -> true, coverage, new int[1]);
    }

    public static Plan plan(String dimension, Vec3D eye, Predicate<Box3D> frustumTest, PortalSource source,
        Settings settings, Predicate<PortalSnapshot> filter) {
        return plan(dimension, eye, frustumTest, source, settings, filter, null);
    }

    public static Plan plan(String dimension, Vec3D eye, Predicate<Box3D> frustumTest, PortalSource source,
        Settings settings, Predicate<PortalSnapshot> filter, ToDoubleBiFunction<Node, PortalSnapshot> coverage) {
        if (settings.maxDepth() <= 0 || settings.maxViews() <= 0) return Plan.EMPTY;
        int[] culled = { 0 };
        var queue = new PriorityQueue<>(ORDER);
        candidates(
            dimension,
            eye,
            ViewCone.UNBOUNDED,
            frustumTest,
            source,
            settings.maxDistance(),
            null,
            filter,
            coverage,
            queue,
            culled);
        return expand(queue, source, settings, filter, coverage, culled);
    }

    /*
     * A child visible through a large opening competes with the remaining roots before they exhaust the budget.
     */
    private static Plan expand(PriorityQueue<Node> queue, PortalSource source, Settings settings,
        Predicate<PortalSnapshot> filter, ToDoubleBiFunction<Node, PortalSnapshot> coverage, int[] culled) {
        List<Node> roots = new ArrayList<>();
        int views = 0;
        while (!queue.isEmpty() && views < settings.maxViews()) {
            var node = queue.remove();
            if (node.parent == null) roots.add(node);
            else node.parent.children.add(node);
            if (node.quality == null) node.quality = qualityFor(node, settings);
            views++;
            if (views == settings.maxViews() || node.depth >= settings.maxDepth() || node.quality == Quality.DEFERRED)
                continue;
            candidates(
                node.portal.targetDimension(),
                node.eyeInTarget,
                node.cone,
                box -> true,
                source,
                settings.nestedDistance(),
                node,
                filter,
                coverage,
                queue,
                culled);
        }
        return new Plan(List.copyOf(roots), views, culled[0] + queue.size());
    }

    private static void candidates(String dimension, Vec3D eye, ViewCone cone, Predicate<Box3D> frustum,
        PortalSource source, double reach, Node parent, Predicate<PortalSnapshot> filter,
        ToDoubleBiFunction<Node, PortalSnapshot> coverage, PriorityQueue<Node> out, int[] culled) {
        Box3D area = Box3D.around(eye, reach, reach, reach);
        int depth = parent == null ? 1 : parent.depth + 1;
        for (PortalSnapshot p : source.portalsIn(dimension, area)) {
            if (!p.hasFlag(PortalFlags.VISIBLE) || !filter.test(p)) {
                continue;
            }
            if (parent != null && isBackOf(p, parent.portal)) {
                continue;
            }
            if (!p.faces(eye, 0)) {
                continue;
            }
            Box3D b = p.bounds();
            if (!frustum.test(b) || !cone.mayContain(b)) {
                culled[0]++;
                continue;
            }
            double dist = Math.max(0.25, p.distanceTo(eye));
            if (dist > reach) {
                continue;
            }
            double score = solidAngle(p, eye, dist);
            if (coverage != null) {
                double visible = coverage.applyAsDouble(parent, p);
                if (visible <= 0) {
                    culled[0]++;
                    continue;
                }
                score = Math.min(score, visible);
            }
            ViewCone own = ViewCone.through(p, eye);
            if (own == null) {
                continue;
            }
            ViewCone nested = cone == ViewCone.UNBOUNDED ? own
                : cone.mapped(p)
                    .and(own);
            double priority = score / depth;
            out.add(
                new Node(
                    p,
                    depth,
                    p.warp()
                        .applyPoint(eye),
                    nested,
                    priority,
                    parent));
        }
    }

    public static boolean isBackOf(PortalSnapshot p, PortalSnapshot parent) {
        if (!p.dimension()
            .equals(parent.targetDimension())) {
            return false;
        }
        Vec3D exit = parent.exitOrigin();
        if (p.frame()
            .origin()
            .distanceSquaredTo(exit) > 1.0e-12) {
            return false;
        }
        Vec3D exitNormal = parent.warp()
            .applyDirection(
                parent.frame()
                    .normal());
        return Math.abs(
            p.frame()
                .normal()
                .dot(exitNormal))
            > 1 - 1.0e-10;
    }

    public static double solidAngle(PortalSnapshot p, Vec3D eye, double dist) {
        if (p.curved()) return Math.min(
            2 * Math.PI,
            p.shape()
                .area() * .5
                / (dist * dist));
        Vec3D toEye = eye.sub(
            p.frame()
                .origin());
        double cos = Math.abs(
            toEye.normalized()
                .dot(
                    p.frame()
                        .normal()));
        return Math.min(
            2 * Math.PI,
            p.shape()
                .area() * Math.max(0.05, cos)
                / (dist * dist));
    }

    private static Quality qualityFor(Node n, Settings s) {
        if (n.priority < s.deferBelow()) {
            return Quality.DEFERRED;
        }
        if (n.priority < s.reducedBelow() || n.depth > 2) {
            return Quality.REDUCED;
        }
        return Quality.FULL;
    }
}
