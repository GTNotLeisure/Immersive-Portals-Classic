package dev.immersiveportals.classic.editor;

import java.nio.FloatBuffer;
import java.util.Arrays;

import net.minecraft.client.Minecraft;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.client.render.FormationEffects;
import dev.immersiveportals.classic.client.render.ObstructionGuide;
import dev.immersiveportals.classic.client.render.PortalCamera;
import dev.immersiveportals.classic.client.render.PortalOutline;
import dev.immersiveportals.classic.client.render.WorldGuide;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.Shape2D;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.editor.EditorHud.GizmoMode;
import dev.immersiveportals.classic.editor.WandGeometry.Handle;
import dev.immersiveportals.classic.editor.WandGeometry.Opening;
import dev.immersiveportals.classic.editor.WandState.Drag;
import dev.immersiveportals.classic.editor.WandState.Lock;

@SideOnly(Side.CLIENT)
public class WandGrid extends WorldGuide {

    private static final FloatBuffer MATRIX = BufferUtils.createFloatBuffer(16);
    private static final int PLANE = 0xffafd3fa;
    private static final int FIXED = 0xfffa2360;
    private static final int[] AXIS_COLORS = { 0xffff5555, 0xff55ff55, 0xff5599ff };
    private static final double[] RING = new double[24];

    static {
        for (int i = 0; i < RING.length; i++) RING[i] = Math.sin(i * 2 * Math.PI / RING.length);
    }

    private static Shape2D meshShape;
    private static double[] mesh;
    private static double[] crossings = new double[64];
    private final Vec3D eye;
    private final int grid;
    private final float pulse;
    private final double seconds;

    public WandGrid(Minecraft mc, float partialTicks, int grid) {
        super(mc.renderViewEntity, partialTicks);
        seconds = FormationEffects.time();
        eye = PortalCamera.captureEye(mc.renderViewEntity, partialTicks, MATRIX);
        this.grid = grid;
        pulse = (float) (0.5 + 0.5 * Math.sin(seconds * 4.4));
    }

    public WandGrid(Minecraft mc, float partialTicks, int grid, Vec3D portalEye) {
        super(portalEye);
        seconds = FormationEffects.time();
        eye = portalEye;
        this.grid = grid;
        pulse = (float) (0.5 + 0.5 * Math.sin(seconds * 4.4));
    }

    public void opening(Opening opening, int color, boolean fill) {
        opening(opening, color, fill, false);
    }

    public void opening(Opening opening, int color, boolean fill, boolean manual) {
        opening(opening, color, fill, manual, 0);
    }

    public void opening(Opening opening, int color, boolean fill, boolean manual, int outer) {
        if (!opening.shape()
            .isRectangular()) {
            aperture(opening, color, fill);
            if (outer != 0) flow(opening, color, outer);
            else contour(opening, color);
            return;
        }
        var frame = opening.frame();
        double w = opening.width() * 0.5;
        double h = opening.height() * 0.5;
        double offset = frame.signedDistance(eye) < 0 ? -0.008 : 0.008;
        if (fill) {
            GL11.glBegin(GL11.GL_QUADS);
            tint(color, 0.13F);
            vertex(frame, -w, -h, offset);
            vertex(frame, w, -h, offset);
            tint(color, 0.035F);
            vertex(frame, w, h, offset);
            vertex(frame, -w, h, offset);
            GL11.glEnd();
        }
        GL11.glLineWidth(1);
        GL11.glBegin(GL11.GL_LINES);
        if (manual) {
            // Both draft ends use the same normalized divisions, even when the exit is scaled.
            for (int i = 1; i < 8; i++) {
                double ratio = i * .25 - 1;
                tint(color, i == 4 ? .68F : i % 2 == 0 ? .43F : .24F);
                vertex(frame, w * ratio, -h, offset);
                vertex(frame, w * ratio, h, offset);
                vertex(frame, -w, h * ratio, offset);
                vertex(frame, w, h * ratio, offset);
            }
        } else {
            divisions(frame, w, h, offset, true, color);
            divisions(frame, h, w, offset, false, color);
        }
        GL11.glEnd();
        if (outer != 0) {
            flow(opening, color, outer);
            return;
        }
        GL11.glLineWidth(2);
        tint(color, 0.96F);
        GL11.glBegin(GL11.GL_LINE_LOOP);
        vertex(frame, -w, -h, offset);
        vertex(frame, -w, h, offset);
        vertex(frame, w, h, offset);
        vertex(frame, w, -h, offset);
        GL11.glEnd();
        GL11.glLineWidth(3);
        GL11.glBegin(GL11.GL_LINES);
        double corner = Math.min(0.28, Math.min(w, h) * 0.36);
        for (int i = 0; i < 4; i++) {
            double u = (i & 1) == 0 ? -w : w;
            double v = i < 2 ? h : -h;
            tint(i == 2 ? EditorStyle.ICE : color, 1);
            vertex(frame, u, v, offset);
            vertex(frame, u - Math.copySign(corner, u), v, offset);
            vertex(frame, u, v, offset);
            vertex(frame, u, v - Math.copySign(corner, v), offset);
        }
        GL11.glEnd();
    }

    public void gizmo(Opening opening) {
        double span = Math.min(opening.width(), opening.height());
        double length = Math.min(.85, Math.max(.12, span * .325));
        var frame = opening.frame();
        var mode = EditorHud.gizmoMode();
        int active = EditorHud.gizmoAxis();
        GL11.glLineWidth(2.5F);
        GL11.glBegin(GL11.GL_LINES);
        for (int i = 1; i <= 3; i++) {
            int axis = (active + i) % 3;
            tint(AXIS_COLORS[axis], axis == active ? 1 : .42F);
            var direction = gizmoDirection(frame, mode, axis, EditorHud.placementRotZ());
            switch (mode) {
                case MOVE -> arrow(frame.origin(), direction, length);
                case ROTATE -> ring(frame.origin(), direction, length, axis == active);
                case SCALE -> {
                    var start = frame.origin()
                        .addScaled(direction, -length);
                    var end = frame.origin()
                        .addScaled(direction, length);
                    edge(start, end);
                    box(frame.movedTo(start), length * .09);
                    box(frame.movedTo(end), length * .09);
                }
            }
        }
        GL11.glEnd();
    }

    public static Vec3D gizmoDirection(Frame3D frame, GizmoMode mode, int axis, int roll) {
        if (mode == GizmoMode.MOVE) return Vec3D.unit(axis);
        if (mode == GizmoMode.SCALE) return switch (axis) {
            case 0 -> frame.axisU();
            case 1 -> frame.axisV();
            default -> frame.axisU()
                .add(frame.axisV())
                .normalized();
        };
        if (axis == 1) return Vec3D.UNIT_Y;
        if (axis == 2) return frame.normal();
        /*
         * Pitch precedes roll in PortalAnchor.frame().
         */
        double angle = Math.toRadians(roll);
        return frame.axisU()
            .mul(Math.cos(angle))
            .addScaled(frame.axisV(), -Math.sin(angle));
    }

    private void arrow(Vec3D center, Vec3D direction, double length) {
        var tip = center.addScaled(direction, length);
        var base = center.addScaled(direction, length * .76);
        var side = direction.anyPerpendicular()
            .mul(length * .13);
        var other = direction.cross(side);
        edge(center, tip);
        edge(tip, base.add(side));
        edge(tip, base.sub(side));
        edge(tip, base.add(other));
        edge(tip, base.sub(other));
    }

    private void ring(Vec3D center, Vec3D axis, double length, boolean active) {
        edge(center, center.addScaled(axis, length));
        var u = axis.anyPerpendicular()
            .mul(length * (active ? .76 : .62));
        var v = axis.cross(u);
        var point = center.add(u);
        for (int i = 1; i <= RING.length; i++) {
            var next = center.addScaled(u, RING[(i + RING.length / 4) % RING.length])
                .addScaled(v, RING[i % RING.length]);
            edge(point, next);
            point = next;
        }
    }

    private void divisions(Frame3D frame, double radius, double extent, double offset, boolean vertical, int color) {
        if (grid == 0) return;
        // Thin out distant subdivisions while keeping a whole-block interval.
        int subdivisions = Math.max(1, grid);
        double step = 1.0 / subdivisions;
        if (radius * 2 * subdivisions > 48 || eye.distanceSquaredTo(frame.origin()) * subdivisions > 450) {
            subdivisions = 1;
            step = Math.ceil(radius * 2 / 32);
        }
        for (int i = 1; i <= 48 && i * step < 2 * radius - 1.0e-5; i++) {
            double p = -radius + i * step;
            tint(color, i % subdivisions == 0 ? 0.58F : 0.21F);
            if (vertical) {
                vertex(frame, p, -extent, offset);
                vertex(frame, p, extent, offset);
            } else {
                vertex(frame, -extent, p, offset);
                vertex(frame, extent, p, offset);
            }
        }
    }

    private void aperture(Opening opening, int color, boolean fill) {
        var shape = opening.shape();
        if (fill) {
            if (!shape.equals(meshShape)) {
                mesh = shape.triangles();
                meshShape = shape;
            }
            GL11.glBegin(GL11.GL_TRIANGLES);
            for (int i = 0; i < mesh.length; i += 2) {
                double v = opening.v(mesh[i + 1]);
                tint(color, (float) (.08 - .09 * v / opening.height()));
                surface(opening, opening.u(mesh[i]), v, .008);
            }
            GL11.glEnd();
        }

        if (grid != 0) {
            var outline = PortalOutline.of(shape);
            int count = outline.segments()
                .size();
            if (crossings.length < count) crossings = new double[count];
            GL11.glLineWidth(1);
            GL11.glBegin(GL11.GL_LINES);
            clippedGrid(opening, color, outline, crossings, true);
            clippedGrid(opening, color, outline, crossings, false);
            GL11.glEnd();
        }
    }

    /**
     * Sorted crossings of all contours leave holes and concave notches empty.
     */
    private void clippedGrid(Opening opening, int color, PortalOutline outline, double[] crossings, boolean vertical) {
        double span = vertical ? opening.width() : opening.height();
        int subdivisions = Math.max(grid, 1);
        double step = 1.0 / subdivisions;
        if (span * subdivisions > 48 || eye.distanceSquaredTo(
            opening.frame()
                .origin())
            * subdivisions > 450) {
            subdivisions = 1;
            step = Math.ceil(span / 32);
        }
        for (int i = 1; i <= 48 && i * step < span - 1e-5; i++) {
            double at = i * step - span * .5;
            tint(color, i % subdivisions == 0 ? .58F : .21F);
            if (opening.shape() instanceof CylinderShape cylinder) {
                if (vertical) {
                    surface(opening, at, -opening.height() * .5, .009);
                    surface(opening, at, opening.height() * .5, .009);
                } else {
                    int n = cylinder.segments();
                    for (int k = 0; k < n; k++) {
                        surface(opening, opening.width() * ((double) k / n - .5), at, .009);
                        surface(opening, opening.width() * ((double) (k + 1) / n - .5), at, .009);
                    }
                }
                continue;
            }

            int n = 0;
            for (var edge : outline.segments()) {
                double u = opening.u(edge.u()), v = opening.v(edge.v());
                double x = opening.u(edge.u() + edge.du() * edge.length());
                double y = opening.v(edge.v() + edge.dv() * edge.length());
                if (vertical) {
                    if ((u < at) != (x < at)) crossings[n++] = v + (y - v) * (at - u) / (x - u);
                } else if ((v < at) != (y < at)) crossings[n++] = u + (x - u) * (at - v) / (y - v);
            }
            Arrays.sort(crossings, 0, n);
            for (int k = 0; k + 1 < n; k += 2) {
                surface(opening, vertical ? at : crossings[k], vertical ? crossings[k] : at, .009);
                surface(opening, vertical ? at : crossings[k + 1], vertical ? crossings[k + 1] : at, .009);
            }
        }
    }

    private void surface(Opening opening, double u, double v, double bias) {
        var vertex = opening.point(u, v, 0);
        // Bias toward the eye even on the concave side and at the back seam.
        point(
            vertex.addScaled(
                eye.sub(vertex)
                    .normalized(),
                bias));
    }

    /**
     * Split the moving dashes at contour breaks, including holes and both circular rims of a closed tube.
     */
    private void flow(Opening opening, int inner, int outer) {
        var outline = PortalOutline.of(opening.shape());
        boolean rectangle = opening.shape()
            .isRectangular();
        double length = rectangle ? 2 * (opening.width() + opening.height()) : outline.length();
        if (length <= 0) return;
        double phase = seconds * .85;
        phase -= Math.floor(phase);
        double start = 0;
        GL11.glLineWidth(2.5F);
        GL11.glBegin(GL11.GL_LINES);
        for (var edge : outline.segments()) {
            double u = opening.u(edge.u());
            double v = opening.v(edge.v());
            double du = opening.u(edge.u() + edge.du() * edge.length()) - u;
            double dv = opening.v(edge.v() + edge.dv() * edge.length()) - v;
            double span = (rectangle ? Math.abs(du) + Math.abs(dv) : edge.length()) * 10 / length;
            if (!(span > 0)) continue;
            tint(inner, 1);
            dashes(opening, u, v, du, dv, start - phase, span, rectangle ? .99 : 1);
            tint(outer, 1);
            dashes(opening, u, v, du, dv, start + phase + .5, span, rectangle ? 1.01 : 1);
            start += span;
        }
        GL11.glEnd();
    }

    private void dashes(Opening opening, double u, double v, double du, double dv, double start, double span,
        double scale) {
        for (double i = Math.floor(start); i < start + span; i++) {
            double a = Math.max(0, (i - start) / span);
            double b = Math.min(1, (i + .5 - start) / span);
            if (b <= a) continue;
            surface(opening, (u + du * a) * scale, (v + dv * a) * scale, .014);
            surface(opening, (u + du * b) * scale, (v + dv * b) * scale, .014);
        }
    }

    public void contour(Opening opening, int color) {
        GL11.glLineWidth(2.5F);
        GL11.glBegin(GL11.GL_LINES);
        tint(color, .98F);
        for (var edge : PortalOutline.of(opening.shape())
            .segments()) {
            surface(opening, opening.u(edge.u()), opening.v(edge.v()), .012);
            surface(
                opening,
                opening.u(edge.u() + edge.du() * edge.length()),
                opening.v(edge.v() + edge.dv() * edge.length()),
                .012);
        }
        GL11.glEnd();
    }

    /**
     * The front plane matches the collision query. Mark the top edge to distinguish ceiling and floor rotations.
     */
    public void volume(Opening opening, PlacementSpace space, int color) {
        double depth = opening.clearance();
        GL11.glLineWidth(1.5F);
        GL11.glBegin(GL11.GL_LINES);
        var outline = PortalOutline.of(opening.shape());
        int step = Math.max(
            1,
            outline.segments()
                .size() / 16);
        int index = 0;
        for (var edge : outline.segments()) {
            double x = opening.u(edge.u()), y = opening.v(edge.v());
            if (index++ % step == 0) {
                tint(color, .74F);
                point(opening.point(x, y, .01));
                tint(color, .32F);
                point(opening.point(x, y, depth));
            }
            tint(color, .38F);
            point(opening.point(x, y, depth));
            point(
                opening.point(
                    opening.u(edge.u() + edge.du() * edge.length()),
                    opening.v(edge.v() + edge.dv() * edge.length()),
                    depth));
        }
        GL11.glEnd();
        double top = Math.min(.25, opening.width() * .18), v = opening.height() * .5;
        GL11.glBegin(GL11.GL_TRIANGLES);
        tint(EditorStyle.ICE, .9F);
        point(opening.point(-top, v - top, .017));
        point(opening.point(top, v - top, .017));
        point(opening.point(0, v, .017));
        GL11.glEnd();
        obstructions(space);
    }

    public void obstructions(PlacementSpace space) {
        if (space == null || space.obstructions()
            .isEmpty()) return;
        var cells = space.obstructions();
        var obstacles = ObstructionGuide.of(cells.subList(0, Math.min(256, cells.size())));
        obstacles.fill(this, seconds, 1);
        obstacles.outline(this, eye, seconds, 1);
    }

    public void footprint(PassageProbe probe, PortalFace face) {
        var portal = face.portal();
        int color = probe.covers(face) ? EditorStyle.MINT : EditorStyle.RED;
        int n = portal.curved() ? 12 : 1;
        var samples = new Vec3D[(n + 1) * (n + 1)];
        boolean reverse = false;
        if (!face.group()
            .twoSided()) {
            var hit = probe.sample(portal, 0, 0, false);
            var other = probe.sample(portal, 0, 0, true);
            var mid = probe.center()
                .addScaled(probe.step(), .5);
            reverse = other != null && (hit == null || other.distanceSquaredTo(mid) < hit.distanceSquaredTo(mid));
        }
        for (int y = 0; y <= n; y++) {
            for (int x = 0; x <= n; x++) {
                var hit = probe.sample(portal, 2.0 * x / n - 1, 2.0 * y / n - 1, reverse);
                if (hit != null) samples[y * (n + 1) + x] = hit.addScaled(
                    eye.sub(hit)
                        .normalized(),
                    .015);
            }
        }
        GL11.glBegin(GL11.GL_TRIANGLES);
        tint(color, .23F);
        for (int y = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int i = y * (n + 1) + x;
                triangle(samples[i], samples[i + 1], samples[i + n + 2]);
                triangle(samples[i], samples[i + n + 2], samples[i + n + 1]);
            }
        }
        GL11.glEnd();
        GL11.glLineWidth(2.5F);
        GL11.glBegin(GL11.GL_LINES);
        tint(color, 1);
        for (int i = 0; i < n; i++) {
            int side = i * (n + 1), last = n * (n + 1) + i;
            edge(samples[i], samples[i + 1]);
            edge(samples[last], samples[last + 1]);
            edge(samples[side], samples[side + n + 1]);
            edge(samples[side + n], samples[side + 2 * n + 1]);
        }
        GL11.glEnd();
        var step = probe.step();
        var center = probe.center();
        var tip = center.add(step);
        var lateral = step.anyPerpendicular()
            .mul(.12);
        var base = tip.addScaled(step, -.22);
        segment(center, tip, color);
        segment(tip, base.add(lateral), color);
        segment(tip, base.sub(lateral), color);
    }

    private void triangle(Vec3D a, Vec3D b, Vec3D c) {
        if (a == null || b == null || c == null) return;
        point(a);
        point(b);
        point(c);
    }

    private void edge(Vec3D a, Vec3D b) {
        if (a == null || b == null) return;
        point(a);
        point(b);
    }

    public void patch(Frame3D plane, Vec3D cursor) {
        if (grid == 0) return;
        Vec3D center = plane.toLocal(cursor);
        double step = 1.0 / Math.max(grid, 1);
        int lines = Math.min(8, Math.max(2, grid));
        double size = lines * step;
        double offset = plane.signedDistance(eye) < 0 ? -0.012 : 0.012;
        GL11.glLineWidth(1);
        GL11.glBegin(GL11.GL_LINES);
        for (int i = -lines; i <= lines; i++) {
            float strength = i == 0 ? 0.9F : 0.42F * (1 - 0.75F * Math.abs(i) / lines);
            tint(PLANE, strength);
            vertex(plane, center.x() + i * step, center.y() - size, offset);
            vertex(plane, center.x() + i * step, center.y() + size, offset);
            vertex(plane, center.x() - size, center.y() + i * step, offset);
            vertex(plane, center.x() + size, center.y() + i * step, offset);
        }
        GL11.glEnd();
    }

    public void circle(Frame3D plane, double radius, int color) {
        if (!(radius > 0 && radius <= 64)) return;
        GL11.glLineWidth(1.5F);
        GL11.glBegin(GL11.GL_LINE_LOOP);
        for (int i = 0; i < 96; i++) {
            double phase = i * Math.PI / 48;
            tint(color, i % 8 == 0 ? 1 : 0.48F);
            vertex(plane, radius * Math.cos(phase), radius * Math.sin(phase), 0);
        }
        GL11.glEnd();
    }

    public void handles(Opening opening, Handle focused, boolean locked, Drag drag) {
        handles(opening, focused, locked, drag.centered());
        if (drag.lock() == Lock.FREE || focused.u() == 0 && focused.v() == 0) return;
        int u = drag.lock() == Lock.WIDTH ? 0 : 1;
        int v = drag.lock() == Lock.HEIGHT ? 0 : 1;
        int color = switch (drag.lock()) {
            case WIDTH -> 0xff03fc4e;
            case HEIGHT -> 0xfffcf803;
            default -> EditorStyle.ICE;
        };
        double size = Math.max(.035, Math.min(.25, Math.sqrt(opening.width() * opening.height()) * .024));
        for (int sign = -1; sign <= 1; sign += 2) {
            var anchor = opening.corner(u * sign, v * sign)
                .addScaled(
                    opening.frame()
                        .axisU(),
                    sign * u * Math.max(size * 2, opening.width() * .1))
                .addScaled(
                    opening.frame()
                        .axisV(),
                    sign * v * Math.max(size * 2, opening.height() * .1));
            lock(anchor, size, color, drag.lock() == Lock.ASPECT);
        }
    }

    private void lock(Vec3D anchor, double size, int color, boolean aspect) {
        Vec3D normal = eye.sub(anchor)
            .normalized();
        if (normal == Vec3D.ZERO) return;
        var right = Vec3D.UNIT_Y.cross(normal);
        if (right.lengthSquared() < 1e-8) right = Vec3D.UNIT_Z.cross(normal);
        var frame = Frame3D.orthonormal(anchor, right, normal.cross(right));
        GL11.glLineWidth(2);
        tint(color, 1);
        GL11.glBegin(GL11.GL_LINE_LOOP);
        vertex(frame, -size, -size, .015);
        vertex(frame, size, -size, .015);
        vertex(frame, size, size * .3, .015);
        vertex(frame, -size, size * .3, .015);
        GL11.glEnd();
        GL11.glBegin(GL11.GL_LINE_STRIP);
        vertex(frame, -size * .6, size * .3, .015);
        vertex(frame, -size * .6, size, .015);
        vertex(frame, -size * .3, size * 1.3, .015);
        vertex(frame, size * .3, size * 1.3, .015);
        vertex(frame, size * .6, size, .015);
        vertex(frame, size * .6, size * .3, .015);
        GL11.glEnd();
        if (aspect) {
            GL11.glBegin(GL11.GL_LINES);
            vertex(frame, -size, -size, .015);
            vertex(frame, size, size * .3, .015);
            GL11.glEnd();
        }
    }

    public void handles(Opening opening, Handle focused, boolean locked, boolean centered) {
        int pivotU = centered ? 0 : -focused.u(), pivotV = centered ? 0 : -focused.v();
        for (int u = -1; u <= 1; u++) {
            for (int v = -1; v <= 1; v++) {
                boolean active = u == focused.u() && v == focused.v();
                boolean fixed = locked && u == pivotU && v == pivotV;
                int color = active ? EditorStyle.GOLD : fixed ? FIXED : EditorStyle.MINT;
                var grip = focused.grip();
                var position = active && u == 0 && v == 0 && grip != null ? opening.frame()
                    .toWorld(grip.x(), grip.y(), grip.z()) : opening.corner(u, v);
                marker(position, color, active);
            }
        }
        if (locked && (focused.u() != 0 || focused.v() != 0)) {
            segment(opening.corner(focused.u(), focused.v()), opening.corner(pivotU, pivotV), FIXED);
        }
    }

    public void cube(Vec3D center, int color) {
        double radius = .045 * Math.pow(Math.max(.04, eye.distanceSquaredTo(center)), .15);
        double phase = (color & 255) * Math.PI / 128;
        var orientation = Quat.axisAngle(Vec3D.UNIT_Y, seconds * 2.4 + phase)
            .mul(Quat.axisAngle(Vec3D.UNIT_X, seconds * 1.7 - phase));
        var frame = Frame3D.fromOrientation(center, orientation);
        GL11.glLineWidth(2);
        tint(color, 1);
        GL11.glBegin(GL11.GL_LINES);
        box(frame, radius);
        GL11.glEnd();
    }

    private void box(Frame3D frame, double radius) {
        for (int i = 0; i < 4; i++) {
            double u = (i & 1) == 0 ? -radius : radius;
            double v = i < 2 ? -radius : radius;
            vertex(frame, u, v, -radius);
            vertex(frame, u, v, radius);
            vertex(frame, u, -radius, v);
            vertex(frame, u, radius, v);
            vertex(frame, -radius, u, v);
            vertex(frame, radius, u, v);
        }
    }

    public void marker(Vec3D point, int color, boolean active) {
        Vec3D direction = eye.sub(point);
        double radius = Math.max(0.027, Math.min(0.14, direction.length() * 0.012));
        if (active) radius *= 1.25 + 0.32 * pulse;
        if (direction.lengthSquared() < 1.0e-8) return;
        Vec3D normal = direction.normalized();
        Vec3D u = normal.anyPerpendicular();
        var frame = new Frame3D(point, u, normal.cross(u));
        GL11.glBegin(GL11.GL_QUADS);
        tint(0xff081526, 0.92F);
        diamond(frame, radius * 1.35, 0.014);
        tint(color, 1);
        diamond(frame, radius, 0.016);
        tint(EditorStyle.ICE, 1);
        diamond(frame, radius * 0.4, 0.018);
        GL11.glEnd();
        if (active) {
            GL11.glLineWidth(1.5F);
            tint(color, 0.9F);
            GL11.glBegin(GL11.GL_LINE_LOOP);
            diamond(frame, radius * 1.7, 0.018);
            GL11.glEnd();
        }
    }

    private void diamond(Frame3D frame, double radius, double offset) {
        vertex(frame, -radius, 0, offset);
        vertex(frame, 0, radius, offset);
        vertex(frame, radius, 0, offset);
        vertex(frame, 0, -radius, offset);
    }

    public void segment(Vec3D start, Vec3D end, int color) {
        GL11.glLineWidth(2);
        tint(color, 0.88F);
        GL11.glBegin(GL11.GL_LINES);
        point(start);
        point(end);
        GL11.glEnd();
    }

    private static void tint(int rgb, float alpha) {
        GL11.glColor4f((rgb >> 16 & 255) / 255F, (rgb >> 8 & 255) / 255F, (rgb & 255) / 255F, alpha);
    }

    private void vertex(Frame3D frame, double u, double v, double n) {
        Vec3D p = frame.toWorld(u, v, n);
        point(p);
    }
}
