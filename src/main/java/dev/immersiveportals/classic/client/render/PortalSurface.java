package dev.immersiveportals.classic.client.render;

import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.init.Blocks;
import net.minecraft.util.IIcon;

import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;

import dev.immersiveportals.classic.client.ClientPortals;
import dev.immersiveportals.classic.compat.GtnlPortals;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.SGCraftPortals;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.geom.Rect2D;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class PortalSurface {

    private static final int EXIT = -1;
    private static final int EXIT_MASK = 1 << 8;
    private static final int EYE = 0;
    private static final int FAR = 5;
    private static final int NEAR = 6;
    private static final int BEFORE_NEAR = 7;
    private static final int GTNL_ELLIPSE_SEGMENTS = 48;
    private static final double[] ELLIPSE_COS = new double[GTNL_ELLIPSE_SEGMENTS];
    private static final double[] ELLIPSE_SIN = new double[GTNL_ELLIPSE_SEGMENTS];

    static {
        for (int i = 0; i < GTNL_ELLIPSE_SEGMENTS; i++) {
            double angle = 2.0 * Math.PI * i / GTNL_ELLIPSE_SEGMENTS;
            ELLIPSE_COS[i] = Math.cos(angle);
            ELLIPSE_SIN[i] = Math.sin(angle);
        }
    }

    // Values contain only world-space positions. Retired snapshots and their geometry can be collected together.
    private static final Map<PortalSnapshot, Vec3D[]> GEOMETRY = new WeakHashMap<>();
    private static final Map<FramelessSurface, Projection> PROJECTIONS = new WeakHashMap<>();

    private static class Projection {

        private PortalCamera observer;
        private PortalSurface source;
        private long generation;
        private long version;
        private boolean deferred;

        private boolean matches(PortalCamera camera, FramelessSurface cells, boolean deferred, float depth) {
            return source != null && observer == camera
                && generation == cells.generation()
                && this.deferred == deferred
                && source.version == version
                && source.nearDepth == depth;
        }

        private void capture(PortalCamera camera, FramelessSurface cells, boolean deferred, PortalSurface surface) {
            observer = camera;
            generation = cells.generation();
            this.deferred = deferred;
            source = surface;
            version = surface.version;
        }
    }

    private final Vector4f[] polygon = vertices();
    private final Vector4f[] scratch = vertices();
    private float[] triangles = new float[72];
    private float[] parentBoundary;
    private int size;
    private long version;
    private int winding;
    private Outside outside;
    private float left;
    private float right;
    private float bottom;
    private float top;
    private float nearDepth = -1;
    private float wallDepth;
    private float nearShift;
    private float minimumW;
    private float maximumW;

    public static void clearProjections() {
        PROJECTIONS.clear();
    }

    private static Vector4f[] vertices() {
        Vector4f[] result = new Vector4f[12];
        Arrays.setAll(result, i -> new Vector4f());
        return result;
    }

    /**
     * Keep the host's first-person hand in front of the final image even while the eye straddles the opening.
     */
    public boolean projectComposite(Minecraft client, PortalCamera camera, PortalSnapshot portal, boolean crossing) {
        float depth = client.gameSettings.thirdPersonView == 0 && !client.gameSettings.hideGUI
            ? PortalCompatibility.handDepth()
            : -1;
        return crossing ? projectCrossing(client, camera, portal, depth) : project(camera, portal, false, depth);
    }

    protected void coverViewport() {
        version++;
        wallDepth = 0;
        winding = size = 0;
        parentBoundary = null;
        nearDepth = left = bottom = -1;
        minimumW = maximumW = right = top = 1;
        polygon[0].set(-1, -1, -1, 1);
        polygon[1].set(1, -1, -1, 1);
        polygon[2].set(1, 1, -1, 1);
        polygon[3].set(-1, 1, -1, 1);
        append(polygon, 4);
    }

    protected void projectCamera(PortalCamera parent, PortalCamera view, PortalSnapshot portal) {
        double scale = portal.warp()
            .scale();
        var camera = parent.apertureDepth(view, scale);
        var eye = camera.eye();
        double offset = portal.signedDistance(eye);
        double margin = Math.max(PortalViewTransition.PLANE_MARGIN, 1e-4 / scale);
        if (Math.abs(offset) < margin) camera = camera.at(eye.addScaled(portal.normalAt(eye), -margin - offset));
        project(camera, portal, false, -1, true);
    }

    /**
     * Project only the forward half-space during first-person prediction. Looking back must still see the source.
     */
    public boolean projectCrossing(Minecraft client, PortalCamera camera, PortalSnapshot portal) {
        return projectCrossing(client, camera, portal, -1);
    }

    private boolean projectCrossing(Minecraft client, PortalCamera camera, PortalSnapshot portal, float depth) {
        if (client.gameSettings.thirdPersonView == 0) {
            var plane = portal.tangentAt(camera.eye())
                .plane();
            var source = plane.project(camera.eye())
                .addScaled(plane.normal(), PortalViewTransition.PLANE_MARGIN);
            return project(camera.at(source), portal, false, depth);
        }
        // A third-person eye can be in the other world while the body is still here. The primary
        // renderer has already drawn the view back through the opening, including the player's skin.
        project(camera, portal, false, -1, true);
        if (outside == null) outside = new Outside();
        outside.invert(this);
        return size > 0;
    }

    private static class Outside {

        private float[] rows = new float[0];
        private float[] lower = new float[0];
        private float[] upper = new float[0];
        private long[] beginning = new long[0];
        private int[] active = new int[0];
        private float[] projected = new float[72];

        private static int next(int a) {
            return a % 9 == 6 ? a - 6 : a + 3;
        }

        private static long key(float height, int index) {
            int bits = Float.floatToRawIntBits(height);
            return (long) (bits ^ (bits >> 31 & 0x7fffffff)) << 32 | index;
        }

        private void invert(PortalSurface target) {
            int length = target.size;
            int vertices = length / 3;
            if (rows.length < vertices + 2) {
                int capacity = Math.max(vertices, Math.max(24, active.length * 2));
                rows = new float[capacity + 2];
                lower = new float[capacity];
                upper = new float[capacity];
                beginning = new long[capacity];
                active = new int[capacity];
            }
            var source = target.triangles;
            target.triangles = projected;
            projected = source;
            target.size = 0;
            target.left = target.bottom = 1;
            target.right = target.top = -1;
            rows[0] = -1;
            rows[1] = 1;
            for (int i = 0; i < vertices; i++) rows[2 + i] = clamp(projected[3 * i + 1]);
            Arrays.sort(rows, 0, vertices + 2);
            int edges = 0;
            for (int a = 0; a < length; a += 3) {
                float ay = projected[a + 1], by = projected[next(a) + 1];
                if (ay != by) beginning[edges++] = key(Math.min(ay, by), a);
            }
            Arrays.sort(beginning, 0, edges);
            int cursor = 0, live = 0;
            // No edge changes order between consecutive vertex heights. Interior triangle edges
            // occur in pairs, so an even-odd fill also handles holes and disjoint frame cells.
            for (int row = 1; row < vertices + 2; row++) {
                float y0 = rows[row - 1], y1 = rows[row];
                if (y1 - y0 <= 0.000001f) continue;
                float mid = (y0 + y1) * 0.5f;
                // Sweep only edges meeting this band. Thin curved strips otherwise revisit every triangle per row.
                long until = key(mid, 0);
                while (cursor < edges && beginning[cursor] < until) active[live++] = (int) beginning[cursor++];
                int count = 0;
                for (int i = 0; i < live; i++) {
                    int a = active[i], b = next(a);
                    float ay = projected[a + 1], by = projected[b + 1];
                    if (Math.max(ay, by) <= mid) continue;
                    active[count] = a;
                    float slope = (projected[b] - projected[a]) / (by - ay);
                    float low = clamp(projected[a] + (y0 - ay) * slope);
                    float high = clamp(projected[a] + (y1 - ay) * slope);
                    int at = count++;
                    while (at > 0 && low + high < lower[at - 1] + upper[at - 1]) {
                        lower[at] = lower[at - 1];
                        upper[at] = upper[at - 1];
                        at--;
                    }
                    lower[at] = low;
                    upper[at] = high;
                }
                live = count;
                for (int i = 0; i <= count; i += 2) {
                    float l0 = i == 0 ? -1 : lower[i - 1], l1 = i == 0 ? -1 : upper[i - 1];
                    float r0 = i == count ? 1 : lower[i], r1 = i == count ? 1 : upper[i];
                    if (r0 - l0 + r1 - l1 <= 0.00001f) continue;
                    var corners = target.polygon;
                    corners[0].set(l0, y0, -1, 1);
                    corners[1].set(r0, y0, -1, 1);
                    corners[2].set(r1, y1, -1, 1);
                    corners[3].set(l1, y1, -1, 1);
                    target.append(corners, 4);
                }
            }
        }

        private static float clamp(float value) {
            return Math.max(-1, Math.min(1, value));
        }
    }

    public float minimumW() {
        return minimumW;
    }

    public float maximumW() {
        return maximumW;
    }

    public float left() {
        return left;
    }

    public float right() {
        return right;
    }

    public float bottom() {
        return bottom;
    }

    public float top() {
        return top;
    }

    /*
     * Bound a candidate without advancing the animated surface or building its detailed mesh.
     */
    protected void projectBounds(PortalCamera camera, PortalSnapshot portal) {
        size = 0;
        wallDepth = nearShift = 0;
        nearDepth = -1;
        left = bottom = 1;
        right = top = -1;
        var r = portal.shape()
            .bounds();
        project(camera, portal.surfacePoint(r.minU(), r.minV()), false, 0);
        project(camera, portal.surfacePoint(r.maxU(), r.minV()), false, 1);
        project(camera, portal.surfacePoint(r.maxU(), r.maxV()), false, 2);
        project(camera, portal.surfacePoint(r.minU(), r.maxV()), false, 3);
        clipped(camera, 4, false, null);
    }

    public boolean project(PortalCamera camera, PortalSnapshot portal) {
        return project(camera, portal, false);
    }

    public boolean project(PortalCamera camera, PortalSnapshot portal, boolean deferred) {
        return project(camera, portal, deferred, -1);
    }

    private boolean project(PortalCamera camera, PortalSnapshot portal, boolean deferred, float depth) {
        return project(camera, portal, deferred, depth, false);
    }

    private void copyProjection(PortalSurface source) {
        if (source == this) return;
        version++;
        size = source.size;
        winding = source.winding;
        nearDepth = source.nearDepth;
        minimumW = source.minimumW;
        maximumW = source.maximumW;
        left = source.left;
        right = source.right;
        bottom = source.bottom;
        top = source.top;
        if (triangles.length < size) triangles = new float[source.triangles.length];
        System.arraycopy(source.triangles, 0, triangles, 0, size);
        if (source.parentBoundary == null) parentBoundary = null;
        else {
            if (parentBoundary == null || parentBoundary.length != source.parentBoundary.length)
                parentBoundary = new float[source.parentBoundary.length];
            System.arraycopy(source.parentBoundary, 0, parentBoundary, 0, parentBoundary.length);
        }
    }

    private boolean project(PortalCamera camera, PortalSnapshot portal, boolean deferred, float depth,
        boolean reverse) {
        var cells = portal.shape() instanceof FramelessShape ? FramelessSurface.of(portal, camera.eye(), reverse)
            : null;
        var cached = cells == null || reverse ? null : PROJECTIONS.computeIfAbsent(cells, ignored -> new Projection());
        if (cached != null && cached.matches(camera, cells, deferred, depth)) {
            copyProjection(cached.source);
            return size > 0 && right > left && top > bottom;
        }
        version++;
        nearDepth = depth;
        Vector4f aperture = deferred ? camera.prepareTerrainProjection() : null;
        wallDepth = reverse ? 0 : camera.wallDepth(portal, deferred);
        /*
         * Split at the biased depth for the eye, but keep the parent's physical exit cut in world space.
         */
        nearShift = deferred || !camera.hasExitPlane() ? wallDepth : 0;
        parentBoundary = camera.projectedBoundary(parentBoundary, deferred);
        size = 0;
        winding = 0;
        minimumW = Float.POSITIVE_INFINITY;
        maximumW = 0;
        left = bottom = 1;
        right = top = -1;
        if (cells != null) {
            for (int i = 0; i < cells.size(); i += 4) {
                for (int k = 0; k < 4; k++) cells.project(i + k, camera, deferred, polygon[k]);
                clipped(camera, 4, deferred, aperture);
            }
            if (cached != null) cached.capture(camera, cells, deferred, this);
            return size > 0 && right > left && top > bottom;
        }
        var points = GEOMETRY.computeIfAbsent(portal, PortalSurface::vertices);
        if (portal.shape() instanceof CylinderShape cylinder) {
            var eye = camera.eye();
            var local = portal.surfaceLocal(eye);
            var r = cylinder.bounds();
            double step = r.width() / cylinder.segments();
            boolean both = portal.drawsBothSides() && !reverse;
            for (int i = 0; i + 2 < points.length; i += 2) {
                var a = points[i];
                var b = points[i + 1];
                var c = points[i + 2];
                var d = points[i + 3];
                // Add a generator at the eye's angle near contact. An inscribed chord can otherwise put
                // the viewer on the wrong side of an inside-facing strip when crossing between vertices.
                double start = r.minU() + (i / 2) * step;
                if (Math.abs(local.z()) < .3 && local.x() > start + 1e-8 && local.x() < start + step - 1e-8) {
                    var lo = portal.surfacePoint(local.x(), r.minV());
                    var hi = portal.surfacePoint(local.x(), r.maxV());
                    strip(camera, a, b, lo, hi, both, reverse, deferred, aperture);
                    strip(camera, lo, hi, c, d, both, reverse, deferred, aperture);
                } else strip(camera, a, b, c, d, both, reverse, deferred, aperture);
            }
        } else {
            GtnlPortals.Visual gtnl = ClientPortals.attached(portal.id()) != null && Mods.gtnlPortals()
                ? GtnlPortals.visual(portal, PortalRenderer.partialTicks())
                : null;
            if (gtnl != null) {
                if (gtnl.hidden()) return false;
                projectGtnl(camera, portal, gtnl, deferred, aperture);
                return size > 0 && right > left && top > bottom;
            }
            double sgReveal = SGCraftPortals.portalReveal(portal);
            if (sgReveal <= 0.001) return false;
            double reveal = Math.min(ClientPortals.spawnReveal(portal.id()), sgReveal);
            if (reveal < 0.999) {
                var bounds = portal.shape()
                    .bounds();
                var center = portal.surfacePoint(bounds.centerU(), bounds.centerV());
                for (int i = 0; i < points.length; i += 3) {
                    for (int j = 0; j < 3; j++) project(camera, center.lerp(points[i + j], reveal), deferred, j);
                    clipped(camera, 3, deferred, aperture);
                }
            } else {
                for (int i = 0; i < points.length; i += 3) {
                    for (int j = 0; j < 3; j++) project(camera, points[i + j], deferred, j);
                    clipped(camera, 3, deferred, aperture);
                }
            }
        }
        return size > 0 && right > left && top > bottom;
    }

    private void projectGtnl(PortalCamera camera, PortalSnapshot portal, GtnlPortals.Visual gtnl, boolean deferred,
        Vector4f aperture) {
        Frame3D frame = portal.frame();
        Vec3D axisU = frame.axisU();
        Vec3D axisV = frame.axisV();
        Vec3D center = frame.origin()
            .addScaled(axisV, gtnl.lift())
            .addScaled(frame.normal(), gtnl.push());
        double hw = gtnl.halfWidth();
        double hh = gtnl.halfHeight();
        if (gtnl.rectangular()) {
            project(
                camera,
                center.addScaled(axisU, -hw)
                    .addScaled(axisV, -hh),
                deferred,
                0);
            project(
                camera,
                center.addScaled(axisU, hw)
                    .addScaled(axisV, -hh),
                deferred,
                1);
            project(
                camera,
                center.addScaled(axisU, hw)
                    .addScaled(axisV, hh),
                deferred,
                2);
            project(
                camera,
                center.addScaled(axisU, -hw)
                    .addScaled(axisV, hh),
                deferred,
                3);
            clipped(camera, 4, deferred, aperture);
            return;
        }
        for (int k = 0; k < GTNL_ELLIPSE_SEGMENTS; k++) {
            int next = (k + 1) % GTNL_ELLIPSE_SEGMENTS;
            Vec3D p0 = center.addScaled(axisU, hw * ELLIPSE_COS[k])
                .addScaled(axisV, hh * ELLIPSE_SIN[k]);
            Vec3D p1 = center.addScaled(axisU, hw * ELLIPSE_COS[next])
                .addScaled(axisV, hh * ELLIPSE_SIN[next]);
            project(camera, center, deferred, 0);
            project(camera, p0, deferred, 1);
            project(camera, p1, deferred, 2);
            clipped(camera, 3, deferred, aperture);
        }
    }

    private static Vec3D[] vertices(PortalSnapshot portal) {
        if (portal.shape() instanceof CylinderShape cylinder) {
            int n = cylinder.segments();
            var r = cylinder.bounds();
            var points = new Vec3D[2 * (n + 1)];
            for (int i = 0; i <= n; i++) {
                double u = i == n ? r.maxU() : r.minU() + r.width() * i / n;
                points[2 * i] = portal.surfacePoint(u, r.minV());
                points[2 * i + 1] = portal.surfacePoint(u, r.maxV());
            }
            return points;
        }
        var uv = portal.shape()
            .triangles();
        var points = new Vec3D[uv.length / 2];
        for (int i = 0; i < points.length; i++) points[i] = portal.surfacePoint(uv[2 * i], uv[2 * i + 1]);
        return points;
    }

    private void strip(PortalCamera camera, Vec3D a, Vec3D b, Vec3D c, Vec3D d, boolean both, boolean reverse,
        boolean deferred, Vector4f aperture) {
        if (!both) {
            double side = c.sub(a)
                .cross(b.sub(a))
                .dot(
                    camera.eye()
                        .sub(a));
            if (reverse ? side >= 0 : side <= 0) return;
        }
        project(camera, a, deferred, 0);
        project(camera, c, deferred, 1);
        project(camera, d, deferred, 2);
        project(camera, b, deferred, 3);
        clipped(camera, 4, deferred, aperture);
    }

    private void project(PortalCamera camera, Vec3D vertex, boolean deferred, int i) {
        if (deferred) camera.projectTerrain(vertex, polygon[i]);
        else camera.project(vertex, polygon[i]);
    }

    private void clipped(PortalCamera camera, int count, boolean deferred, Vector4f aperture) {
        int any = 0, all = ~0;
        for (int i = 0; i < count; i++) {
            Vector4f p = polygon[i];
            if (!p.isFinite()) return;
            int mask = p.w < 1e-5f ? 1 : 0;
            if (p.x < -p.w) mask |= 1 << 1;
            if (p.x > p.w) mask |= 1 << 2;
            if (p.y < -p.w) mask |= 1 << 3;
            if (p.y > p.w) mask |= 1 << 4;
            if (p.z > p.w) mask |= 1 << FAR;
            if (p.z + (double) nearShift < (double) nearDepth * p.w) mask |= 1 << NEAR;
            if (aperture != null && distance(p, EXIT, aperture) < 0) mask |= EXIT_MASK;
            any |= mask;
            all &= mask;
        }
        boolean retainNear = deferred || !camera.hasExitPlane();
        if ((all & ~(1 << NEAR)) != 0 || !retainNear && all != 0) return;
        // A cell wholly inside the frustum or entirely before the near plane needs no interpolation.
        if (any == 0 || any == (1 << NEAR) && all == any) {
            append(polygon, count);
            return;
        }

        Vector4f[] input = polygon;
        Vector4f[] output = scratch;
        for (int plane = aperture == null ? EYE : EXIT; plane <= FAR && count >= 3; plane++) {
            if ((any & (plane == EXIT ? EXIT_MASK : 1 << plane)) == 0) continue;
            count = clip(input, count, output, plane, aperture);
            Vector4f[] swap = input;
            input = output;
            output = swap;
        }
        if (count < 3) {
            return;
        }

        // Split at the near limit before clamping depth. Clamping only the three
        // original vertices would let distant walls show through the rest of the aperture.
        if ((any & 1 << NEAR) == 0 || all == 1 << NEAR) {
            append(input, count);
            return;
        }
        append(output, clip(input, count, output, NEAR, null));
        if (retainNear) {
            append(output, clip(input, count, output, BEFORE_NEAR, null));
        }
    }

    private int clip(Vector4f[] input, int count, Vector4f[] output, int plane, Vector4f aperture) {
        int written = 0;
        Vector4f a = input[count - 1];
        double da = distance(a, plane, aperture);
        for (int i = 0; i < count; i++) {
            Vector4f b = input[i];
            double db = distance(b, plane, aperture);
            if (da * db < 0) {
                /*
                 * Adjacent triangles traverse their shared edge in opposite directions. Match before dividing by W.
                 */
                double inverse = 1 / (da - db);
                output[written++].set(
                    (float) ((b.x * da - a.x * db) * inverse),
                    (float) ((b.y * da - a.y * db) * inverse),
                    (float) ((b.z * da - a.z * db) * inverse),
                    (float) ((b.w * da - a.w * db) * inverse));
            }
            if (db >= 0) {
                output[written++].set(b);
            }
            a = b;
            da = db;
        }
        return written;
    }

    private double distance(Vector4f vertex, int plane, Vector4f aperture) {
        double w = vertex.w;
        return switch (plane) {
            case EXIT -> (double) aperture.x * vertex.x + (double) aperture.y * vertex.y
                + (double) aperture.z * vertex.z
                + aperture.w * w;
            case EYE -> w - 0.00001f;
            case 1 -> w + vertex.x;
            case 2 -> w - vertex.x;
            case 3 -> w + vertex.y;
            case 4 -> w - vertex.y;
            case FAR -> w - vertex.z;
            case NEAR -> vertex.z + (double) nearShift - nearDepth * w;
            case BEFORE_NEAR -> nearDepth * w - (vertex.z + (double) nearShift);
            default -> throw new IllegalArgumentException("Invalid clipping plane");
        };
    }

    private void append(Vector4f[] points, int count) {
        if (count < 3) {
            return;
        }
        int needed = size + 9 * (count - 2);
        if (needed > triangles.length) {
            triangles = Arrays.copyOf(triangles, Math.max(needed, triangles.length * 2));
        }
        for (int i = 2; i < count; i++) {
            append(points[0]);
            append(points[i - 1]);
            append(points[i]);
        }
    }

    private void append(Vector4f point) {
        float x = point.x / point.w;
        float y = point.y / point.w;
        minimumW = Math.min(minimumW, point.w);
        maximumW = Math.max(maximumW, point.w);
        left = Math.min(left, x);
        right = Math.max(right, x);
        bottom = Math.min(bottom, y);
        top = Math.max(top, y);
        triangles[size++] = x;
        triangles[size++] = y;
        triangles[size++] = Math.max(nearDepth, Math.min(1.0f, (point.z + wallDepth) / point.w));
    }

    /**
     * Untextured depth of the same clipped triangles used by the scene composite.
     */
    public void drawAperture() {
        try (var clip = parentBoundary == null ? null : PortalCurveClip.surface(parentBoundary, false)) {
            drawProjectedAperture();
        }
    }

    /**
     * A depth pass with its own clipping program supplies the parent boundary once for the whole view.
     */
    public void drawProjectedAperture() {
        drawTriangles(0, 0, false);
    }

    public boolean folded() {
        if (winding != 0) return winding == 3;
        for (int i = 0; i < size; i += 9) {
            float u = triangles[i + 3] - triangles[i], v = triangles[i + 4] - triangles[i + 1];
            float x = triangles[i + 6] - triangles[i], y = triangles[i + 7] - triangles[i + 1];
            float area = u * y - v * x;
            if (Math.abs(area) < 1e-10f) continue;
            winding |= area > 0 ? 1 : 2;
            if (winding == 3) return true;
        }
        return false;
    }

    public void scissor(int width, int height) {
        scissor(width, height, 0, 0, 0);
    }

    public void scissor(int width, int height, int margin, int offsetX, int offsetY) {
        int x0 = Math.max(0, (int) ((0.5f + 0.5f * left) * width) - 1);
        int y0 = Math.max(0, (int) ((0.5f + 0.5f * bottom) * height) - 1);
        int x1 = Math.min(width, (int) ((0.5f + 0.5f * right) * width) + 2);
        int y1 = Math.min(height, (int) ((0.5f + 0.5f * top) * height) + 2);
        GL11.glEnable(GL11.GL_SCISSOR_TEST);
        x0 = Math.max(0, x0 - margin);
        y0 = Math.max(0, y0 - margin);
        x1 = Math.min(width, x1 + margin);
        y1 = Math.min(height, y1 + margin);
        GL11.glScissor(x0 + offsetX, y0 + offsetY, x1 - x0, y1 - y0);
    }

    private static void prepareSurface() {
        GL11.glDisable(GL11.GL_FOG);
        GL11.glDisable(GL11.GL_ALPHA_TEST);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glDisable(GL11.GL_BLEND);
        GL11.glDisable(GL11.GL_CULL_FACE);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(GL11.GL_LEQUAL);
        GL11.glDepthMask(true);
        OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glColor4f(1, 1, 1, 1);
    }

    public void drawFallback(Minecraft mc, PortalSnapshot portal, Vec3D eye, boolean writeDepth) {
        prepareSurface();
        GL11.glDepthMask(writeDepth);
        mc.getTextureManager()
            .bindTexture(TextureMap.locationBlocksTexture);
        IIcon icon = Blocks.portal.getIcon(2, 0);
        Rect2D bounds = portal.shape()
            .bounds();
        double[] points = portal.shape()
            .triangles();
        GL11.glBegin(GL11.GL_TRIANGLES);
        try {
            for (int i = 0; i < points.length; i += 2) {
                double u = points[i];
                double v = points[i + 1];
                Vec3D point = portal.surfacePoint(u, v)
                    .sub(eye);
                GL11.glTexCoord2f(
                    icon.getInterpolatedU(16 * (u - bounds.minU()) / bounds.width()),
                    icon.getInterpolatedV(16 * (bounds.maxV() - v) / bounds.height()));
                GL11.glVertex3f((float) point.x(), (float) point.y(), (float) point.z());
            }
        } finally {
            GL11.glEnd();
        }
    }

    public void depthMask(boolean far) {
        prepareSurface();
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glColorMask(false, false, false, false);
        if (far) GL11.glDepthFunc(GL11.GL_ALWAYS);
        emit(0, 0, far);
    }

    public void drawDepthProbe() {
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        try {
            prepareSurface();
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDepthMask(false);
            GL11.glColorMask(false, false, false, false);
            emit(0, 0, false);
        } finally {
            GL11.glPopAttrib();
        }
    }

    public void composite(int texture, float uScale, float vScale) {
        prepareSurface();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        emit(uScale, vScale, false);
    }

    /*
     * Punch out the opening only where the camera's world has no closer surface.
     */
    protected void maskCamera() {
        prepareSurface();
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GL11.glDisable(GL11.GL_STENCIL_TEST);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glColorMask(false, false, false, true);
        GL11.glClearColor(0, 0, 0, 1);
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
        GL11.glColorMask(true, true, true, true);
        GL11.glColor4f(0, 0, 0, 0);
        emit(0, 0, false);
    }

    protected void compositeCamera(int texture, float uScale, float vScale) {
        prepareSurface();
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture);
        GL11.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT);
        try {
            GL11.glEnable(GL11.GL_ALPHA_TEST);
            GL11.glAlphaFunc(GL11.GL_GREATER, 0);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
            emit(uScale, vScale, false);
        } finally {
            GL11.glPopAttrib();
        }
    }

    public static void disableWorldPlanes() {
        // Projected triangles have already passed the exit clip. These equations use world-space coordinates.
        for (int plane = GL11.GL_CLIP_PLANE0; plane <= GL11.GL_CLIP_PLANE4; plane++) GL11.glDisable(plane);
    }

    private void emit(float uScale, float vScale, boolean far) {
        GL11.glMatrixMode(GL11.GL_PROJECTION);
        GL11.glLoadIdentity();
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glLoadIdentity();
        GL11.glPushAttrib(GL11.GL_POLYGON_BIT | GL11.GL_ENABLE_BIT);
        try {
            disableWorldPlanes();
            if (far) {
                GL11.glDisable(GL11.GL_POLYGON_OFFSET_FILL);
            } else {
                /*
                 * Limit slope compensation to a fraction of a pixel so a grazing wall still hides the opening.
                 */
                GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
                GL11.glPolygonOffset(-1f / 64, -4);
            }
            // Only the real aperture has a geometric depth. Clearing its assigned stencil region uses synthetic far
            // depth.
            try (
                var clip = far || parentBoundary == null ? null : PortalCurveClip.surface(parentBoundary, uScale > 0)) {
                drawTriangles(uScale, vScale, far);
            }
        } finally {
            GL11.glPopAttrib();
        }
    }

    private void drawTriangles(float uScale, float vScale, boolean far) {
        // Coordinates already include the perspective divide, so each fragment samples the
        // destination pixel at the same screen position.
        GL11.glBegin(GL11.GL_TRIANGLES);
        try {
            for (int i = 0; i < size; i += 3) {
                float x = triangles[i];
                float y = triangles[i + 1];
                if (uScale > 0) {
                    GL11.glTexCoord2f((0.5f + 0.5f * x) * uScale, (0.5f + 0.5f * y) * vScale);
                }
                GL11.glVertex3f(x, y, far ? 1 : triangles[i + 2]);
            }
        } finally {
            GL11.glEnd();
        }
    }
}
