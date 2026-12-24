package dev.immersiveportals.classic.editor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiScreen;

import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.GL11;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.render.PortalOutline;
import dev.immersiveportals.classic.core.geom.AnnulusShape;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.geom.PolygonShape;
import dev.immersiveportals.classic.core.geom.Rect2D;
import dev.immersiveportals.classic.core.geom.RectShape;
import dev.immersiveportals.classic.core.geom.Shape2D;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.editor.PortalPattern.Form;
import dev.immersiveportals.classic.editor.PortalPattern.Point;

@SideOnly(Side.CLIENT)
public class ShapeCanvas extends Gui {

    private static final int GRID = PortalPattern.GRID;
    private static final int WIDTH = 158;
    private static final int HEIGHT = 120;
    private final Rect2D box;
    private final double scale;
    private final double left;
    private final double bottom;
    private final Shape2D initial;
    private final List<Point> points = new ArrayList<>();
    private final ArrayDeque<Edit> history = new ArrayDeque<>();
    private boolean dragRecorded;
    private Form selected;
    private PortalPattern draft;
    private Shape2D preview;
    private double[] triangles;
    private int parameter;
    private double yaw = .62;
    private double pitch = .35;
    private double[] projectedX = new double[0];
    private double[] projectedY = new double[0];
    private boolean[] front = new boolean[0];
    private int grab;
    private int grabY;
    private int grabbedPoint = -1;
    private boolean rotating;
    private Point keyboardCursor = new Point(GRID / 2, GRID / 2);

    private record Edit(Form form, int parameter, List<Point> points, Point cursor, boolean original) {}

    public ShapeCanvas(Shape2D current, double width, double height) {
        box = Rect2D.centered(width, height);
        scale = Math.min((WIDTH - 14) / width, (HEIGHT - 14) / height);
        left = (WIDTH - width * scale) / 2;
        bottom = (HEIGHT + height * scale) / 2;
        var bounds = current.bounds();
        initial = current.translated(-bounds.centerU(), -bounds.centerV())
            .scaled(width / bounds.width(), height / bounds.height());
        reset();
    }

    private void reset() {
        release();
        draft = null;
        points.clear();
        parameter = 0;
        selected = switch (initial) {
            case CylinderShape cylinder -> cylinder.closed() ? Form.CYLINDER : Form.ARC;
            case AnnulusShape ignored -> Form.RING;
            case FramelessShape door -> Form.FRAMELESS.accepts(door.range()) ? Form.FRAMELESS : null;
            case RectShape ignored -> Form.RECTANGLE;
            case PolygonShape polygon -> recognize(polygon);
            default -> null;
        };
        keyboardCursor = points.isEmpty() ? new Point(GRID / 2, GRID / 2) : points.get(0);
        if (selected != null) parameter = parameterFor(selected);
        setPreview(initial);
    }

    private Form recognize(PolygonShape polygon) {
        Form presetForm = PortalPattern.recognize(polygon);
        if (presetForm != Form.CUSTOM) return presetForm;
        if (polygon.vertexCount() > PortalPattern.MAX_POINTS) return null;
        var grid = new ArrayList<Point>();
        for (var point : polygon.vertices()) {
            int gu = (int) Math.round(Math.max(0, Math.min(GRID, (point.u() - box.minU()) * GRID / box.width())));
            int gv = (int) Math.round(Math.max(0, Math.min(GRID, (point.v() - box.minV()) * GRID / box.height())));
            var snapped = new Point(gu, gv);
            if (!grid.contains(snapped)) grid.add(snapped);
        }
        if (!PortalPattern.simple(grid)) return null;
        points.addAll(grid);
        return Form.CUSTOM;
    }

    private void setPreview(Shape2D shape) {
        preview = shape;
        triangles = shape == null || shape instanceof CylinderShape ? null : shape.triangles();
    }

    public int parameter() {
        return parameter;
    }

    public void adjust(int direction, boolean fine) {
        int next = parameter;
        if (selected == Form.FRAMELESS) next = Math.max(3, Math.min(12, parameter + direction));
        if (selected == Form.RING) next = Math.max(1, Math.min(99, parameter + direction * (fine ? 1 : 5)));
        if (selected == Form.ARC) {
            int degrees = Math.max(1, Math.min(359, Math.abs(parameter) + direction * (fine ? 1 : 15)));
            next = parameter < 0 ? -degrees : degrees;
        }
        if (next == parameter) return;
        remember();
        parameter = next;
        update();
    }

    public void flip() {
        if (selected == Form.ARC || selected == Form.CYLINDER) {
            remember();
            parameter = -parameter;
            update();
        }
    }

    public boolean drag(int x) {
        return drag(x, grabY);
    }

    public boolean drag(int x, int y) {
        if (rotating) {
            yaw = Math.IEEEremainder(yaw + (x - grab) * .025, 2 * Math.PI);
            pitch = Math.max(-1.48, Math.min(1.48, pitch + (y - grabY) * .018));
            grab = x;
            grabY = y;
            return true;
        }
        if (grabbedPoint < 0 || grabbedPoint >= points.size()) return false;
        var next = cursor(x, y);
        if (next != null && !points.contains(next)) {
            if (!dragRecorded) remember();
            dragRecorded = true;
            keyboardCursor = next;
            points.set(grabbedPoint, next);
            update();
        }
        return true;
    }

    public void release() {
        dragRecorded = false;
        rotating = false;
        grabbedPoint = -1;
    }

    public Form selected() {
        return selected;
    }

    public PortalPattern draft() {
        return draft;
    }

    public Shape2D preview() {
        return preview;
    }

    public int count() {
        return points.size();
    }

    private int parameterFor(Form form) {
        if (form == Form.FRAMELESS && initial instanceof FramelessShape door && form.accepts(door.range()))
            return door.range();
        if (form == Form.RING && initial instanceof AnnulusShape ring)
            return Math.max(1, Math.min(99, (int) Math.round(ring.innerRatio() * 100)));
        if ((form == Form.ARC || form == Form.CYLINDER) && initial instanceof CylinderShape cylinder) {
            int value = (int) Math.round(Math.toDegrees(cylinder.angleRadians()));
            if (form.accepts(value)) return value;
        }
        return form.initial();
    }

    public void select(Form form) {
        if (form == null) {
            if (preview != initial) remember();
            reset();
            return;
        }
        if (form == selected && parameter == parameterFor(form) && preview != initial) return;
        remember();
        selected = form;
        parameter = parameterFor(form);
        release();
        update();
    }

    private void remember() {
        if (history.size() >= 64) history.removeFirst();
        history.addLast(new Edit(selected, parameter, List.copyOf(points), keyboardCursor, preview == initial));
    }

    public boolean canUndo() {
        return !history.isEmpty();
    }

    public void undo() {
        var edit = history.pollLast();
        if (edit == null) return;
        release();
        selected = edit.form();
        parameter = edit.parameter();
        points.clear();
        points.addAll(edit.points());
        keyboardCursor = edit.cursor();
        if (edit.original()) {
            draft = null;
            setPreview(initial);
        } else update();
    }

    private void update() {
        draft = null;
        setPreview(null);
        if (selected == null) {
            setPreview(initial);
            return;
        }
        if (selected == Form.CUSTOM && !PortalPattern.simple(points)) return;
        var pattern = new PortalPattern(selected, selected == Form.CUSTOM ? points : List.of(), parameter);
        setPreview(pattern.reshape(initial));
        var bounds = preview.bounds();
        if (bounds.width() >= PortalEdit.MIN_SIZE && bounds.height() >= PortalEdit.MIN_SIZE) draft = pattern;
    }

    private Point cursor(int x, int y) {
        double u = (x - left) * GRID / (box.width() * scale);
        double v = (bottom - y) * GRID / (box.height() * scale);
        if (u < -1 || u > GRID + 1 || v < -1 || v > GRID + 1) return null;
        return new Point(
            (int) Math.round(Math.max(0, Math.min(GRID, u))),
            (int) Math.round(Math.max(0, Math.min(GRID, v))));
    }

    public boolean click(int x, int y, int button) {
        release();
        if (x < 0 || y < 0 || x >= WIDTH || y >= HEIGHT) return false;
        if (preview instanceof CylinderShape) {
            rotating = button == 0;
            grab = x;
            grabY = y;
            if (button == 1) {
                if (selected == null && preview instanceof CylinderShape c)
                    select(c.closed() ? Form.CYLINDER : Form.ARC);
                flip();
            }
            return true;
        }
        if (button == 1) {
            if (selected == Form.CUSTOM) {
                var hover = cursor(x, y);
                int idx = hover == null ? -1 : points.indexOf(hover);
                if (idx >= 0) {
                    keyboardCursor = hover;
                    remember();
                    points.remove(idx);
                    update();
                } else {
                    undo();
                }
            }
            return true;
        }
        var point = cursor(x, y);
        if (button != 0 || point == null) return true;
        keyboardCursor = point;
        grabbedPoint = points.indexOf(point);
        if (grabbedPoint < 0 && points.size() >= PortalPattern.MAX_POINTS) return true;
        if (grabbedPoint >= 0 && selected == Form.CUSTOM) return true;
        remember();
        dragRecorded = true;
        selected = Form.CUSTOM;
        parameter = 0;
        if (grabbedPoint < 0) {
            if (GuiScreen.isShiftKeyDown() && points.size() >= 3) {
                grabbedPoint = insertOnNearestEdge(point);
            } else {
                grabbedPoint = points.size();
                points.add(point);
            }
        }
        update();
        return true;
    }

    public boolean keyPressed(int key, boolean shift, boolean ctrl) {
        int dx = key == Keyboard.KEY_LEFT ? -1 : key == Keyboard.KEY_RIGHT ? 1 : 0;
        int dy = key == Keyboard.KEY_UP ? 1 : key == Keyboard.KEY_DOWN ? -1 : 0;
        boolean place = key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER || key == Keyboard.KEY_SPACE;
        int delta = key == Keyboard.KEY_ADD || key == Keyboard.KEY_EQUALS ? 1
            : key == Keyboard.KEY_SUBTRACT || key == Keyboard.KEY_MINUS ? -1 : 0;
        if (delta != 0 && (selected == Form.RING || selected == Form.ARC || selected == Form.FRAMELESS)) {
            adjust(delta, shift);
            return true;
        }
        if (preview instanceof CylinderShape) {
            if (dx != 0 || dy != 0) {
                yaw = Math.IEEEremainder(yaw + dx * (shift ? .025 : .1), 2 * Math.PI);
                pitch = Math.max(-1.48, Math.min(1.48, pitch - dy * (shift ? .025 : .1)));
                return true;
            }
            if (place && !Keyboard.isRepeatEvent()) flip();
            return place;
        }
        int index = points.indexOf(keyboardCursor);
        if (dx != 0 || dy != 0) {
            int step = shift ? 4 : 1;
            var next = new Point(
                Math.max(0, Math.min(GRID, keyboardCursor.u() + step * dx)),
                Math.max(0, Math.min(GRID, keyboardCursor.v() + step * dy)));
            if (ctrl && selected == Form.CUSTOM && index >= 0) {
                if (points.contains(next)) return true;
                remember();
                points.set(index, next);
                update();
            }
            keyboardCursor = next;
            return true;
        }
        if (key == Keyboard.KEY_PRIOR || key == Keyboard.KEY_NEXT) {
            if (!points.isEmpty()) {
                int target = index < 0 ? 0 : Math.floorMod(index + (key == Keyboard.KEY_NEXT ? 1 : -1), points.size());
                keyboardCursor = points.get(target);
            }
            return true;
        }
        if (place) {
            if (Keyboard.isRepeatEvent() || index >= 0 || points.size() >= PortalPattern.MAX_POINTS) return true;
            remember();
            selected = Form.CUSTOM;
            parameter = 0;
            if (shift && points.size() >= 3) insertOnNearestEdge(keyboardCursor);
            else points.add(keyboardCursor);
            update();
            return true;
        }
        if (key == Keyboard.KEY_DELETE && selected == Form.CUSTOM && index >= 0) {
            remember();
            points.remove(index);
            update();
            return true;
        }
        return false;
    }

    public String coordinates() {
        return keyboardCursor.u() + ", " + keyboardCursor.v();
    }

    private int insertOnNearestEdge(Point point) {
        int bestIndex = points.size();
        double bestDist = Double.POSITIVE_INFINITY;
        for (int i = 0; i < points.size(); i++) {
            var a = points.get(i);
            var b = points.get((i + 1) % points.size());
            double dx = b.u() - a.u(), dy = b.v() - a.v();
            double lenSq = dx * dx + dy * dy;
            double t = lenSq < 1e-6 ? 0
                : Math.max(0, Math.min(1, ((point.u() - a.u()) * dx + (point.v() - a.v()) * dy) / lenSq));
            double px = a.u() + t * dx - point.u();
            double py = a.v() + t * dy - point.v();
            double dist = px * px + py * py;
            if (dist < bestDist) {
                bestDist = dist;
                bestIndex = i + 1;
            }
        }
        points.add(bestIndex, point);
        return bestIndex;
    }

    private double x(int u) {
        return left + u * box.width() * scale / GRID;
    }

    private double y(int v) {
        return bottom - v * box.height() * scale / GRID;
    }

    public void draw(int x, int y, int mouseX, int mouseY, boolean focused) {
        drawRect(x, y, x + WIDTH, y + HEIGHT, EditorStyle.INSET);
        boolean custom = selected == Form.CUSTOM;
        var cursor = preview instanceof CylinderShape ? null
            : focused ? keyboardCursor : cursor(mouseX - x, mouseY - y);
        int color = custom && preview == null && count() >= 3 ? EditorStyle.RED : EditorStyle.MINT;
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_CURRENT_BIT | GL11.GL_COLOR_BUFFER_BIT | GL11.GL_LINE_BIT);
        GL11.glPushMatrix();
        try {
            GL11.glTranslated(x, y, 0);
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glLineWidth(1);
            GL11.glBegin(GL11.GL_LINES);
            for (int i = 0; i <= GRID; i++) {
                tint(EditorStyle.MUTED, i % 16 == 0 ? .75F : i % 4 == 0 ? .38F : .12F);
                if (i % 4 == 0 || box.width() * scale >= GRID * 2) {
                    GL11.glVertex2d(x(i), y(0));
                    GL11.glVertex2d(x(i), y(GRID));
                }
                if (i % 4 == 0 || box.height() * scale >= GRID * 2) {
                    GL11.glVertex2d(x(0), y(i));
                    GL11.glVertex2d(x(GRID), y(i));
                }
            }
            GL11.glEnd();
            if (preview instanceof CylinderShape cylinder) drawCylinder(cylinder);
            else if (triangles != null) {
                tint(color, .2F);
                GL11.glBegin(GL11.GL_TRIANGLES);
                for (int i = 0; i < triangles.length; i += 2) vertex(triangles[i], triangles[i + 1]);
                GL11.glEnd();
                GL11.glLineWidth(2);
                GL11.glBegin(GL11.GL_LINES);
                tint(color, 1);
                for (var edge : PortalOutline.of(preview)
                    .segments()) {
                    vertex(edge.u(), edge.v());
                    vertex(edge.u() + edge.du() * edge.length(), edge.v() + edge.dv() * edge.length());
                }
                GL11.glEnd();
            }
            if (custom && !points.isEmpty()) {
                GL11.glLineWidth(2);
                GL11.glBegin(GL11.GL_LINE_STRIP);
                tint(color, 1);
                for (var point : points) GL11.glVertex2d(x(point.u()), y(point.v()));
                if (cursor != null && grabbedPoint < 0) {
                    tint(EditorStyle.GOLD, 1);
                    GL11.glVertex2d(x(cursor.u()), y(cursor.v()));
                }
                GL11.glEnd();
                for (var point : points) marker(point, point == points.get(0) ? EditorStyle.GOLD : EditorStyle.ICE);
            }
            if (cursor != null) {
                marker(cursor, EditorStyle.GOLD);
                if (focused) {
                    double cx = x(cursor.u()), cy = y(cursor.v());
                    tint(EditorStyle.ICE, 1);
                    GL11.glLineWidth(1.5F);
                    GL11.glBegin(GL11.GL_LINE_LOOP);
                    GL11.glVertex2d(cx - 4, cy - 4);
                    GL11.glVertex2d(cx + 4, cy - 4);
                    GL11.glVertex2d(cx + 4, cy + 4);
                    GL11.glVertex2d(cx - 4, cy + 4);
                    GL11.glEnd();
                }
            }
        } finally {
            GL11.glPopMatrix();
            GL11.glPopAttrib();
        }
    }

    /**
     * Orthographic preview with a highlighted center generator and the two rims. Drag to turn it.
     */
    private void drawCylinder(CylinderShape cylinder) {
        var bounds = cylinder.bounds();
        var axes = new Frame3D(Vec3D.ZERO, Vec3D.UNIT_X, Vec3D.UNIT_Y);
        var center = cylinder.worldBounds(axes)
            .center();
        double cos = Math.cos(yaw), sin = Math.sin(yaw);
        double depth = Math.sin(pitch), vertical = Math.cos(pitch);
        int n = cylinder.segments();
        if (projectedX.length <= n) {
            projectedX = new double[n + 1];
            projectedY = new double[n + 1];
            front = new boolean[n + 1];
        }
        double reachX = 0, reachY = 0;
        for (int i = 0; i <= n; i++) {
            double u = bounds.minU() + bounds.width() * i / n;
            var point = cylinder.point(axes, u, 0)
                .sub(center);
            projectedX[i] = point.x() * cos + point.z() * sin;
            projectedY[i] = depth * (point.z() * cos - point.x() * sin);
            reachX = Math.max(reachX, Math.abs(projectedX[i]));
            reachY = Math.max(reachY, Math.abs(projectedY[i]));
            front[i] = Math.cos((u - bounds.centerU()) / cylinder.radius() + yaw) > 0;
        }
        double halfHeight = bounds.height() * .5 * vertical;
        double zoom = Math.min((WIDTH * .5 - 8) / Math.max(1e-6, reachX), (HEIGHT * .5 - 8) / (reachY + halfHeight));
        double h = halfHeight * zoom;
        GL11.glTranslated(WIDTH * .5, HEIGHT * .5, 0);
        // Keep the entire turn in two batches, even for the closed strip with 96 generators.
        GL11.glBegin(GL11.GL_QUADS);
        for (int i = 1; i <= n; i++) {
            tint(front[i] ? EditorStyle.MINT : EditorStyle.ICE, front[i] ? .22F : .1F);
            corner(i - 1, zoom, -h);
            corner(i, zoom, -h);
            corner(i, zoom, h);
            corner(i - 1, zoom, h);
        }
        GL11.glEnd();
        GL11.glLineWidth(1.6F);
        GL11.glBegin(GL11.GL_LINES);
        for (int i = 0; i <= n; i++) {
            if (i > 0) {
                tint(front[i] ? EditorStyle.MINT : EditorStyle.ICE, front[i] ? 1 : .65F);
                corner(i - 1, zoom, -h);
                corner(i, zoom, -h);
                corner(i - 1, zoom, h);
                corner(i, zoom, h);
            }
            boolean centerLine = i == n / 2;
            boolean rim = !cylinder.closed() && (i == 0 || i == n);
            if (centerLine || rim || i > 0 && i < n && i % Math.max(1, n / 12) == 0) {
                tint(centerLine ? EditorStyle.GOLD : EditorStyle.MINT, centerLine || rim ? 1 : .24F);
                corner(i, zoom, -h);
                corner(i, zoom, h);
            }
        }
        GL11.glEnd();
    }

    private void corner(int i, double zoom, double h) {
        GL11.glVertex2d(projectedX[i] * zoom, projectedY[i] * zoom + h);
    }

    private void marker(Point point, int color) {
        double x = x(point.u()), y = y(point.v());
        GL11.glBegin(GL11.GL_QUADS);
        tint(color, 1);
        GL11.glVertex2d(x - 1.6, y - 1.6);
        GL11.glVertex2d(x + 1.6, y - 1.6);
        GL11.glVertex2d(x + 1.6, y + 1.6);
        GL11.glVertex2d(x - 1.6, y + 1.6);
        GL11.glEnd();
    }

    private void vertex(double u, double v) {
        GL11.glVertex2d(WIDTH * .5 + u * scale, HEIGHT * .5 - v * scale);
    }

    private static void tint(int rgb, float alpha) {
        GL11.glColor4f((rgb >> 16 & 255) / 255F, (rgb >> 8 & 255) / 255F, (rgb & 255) / 255F, alpha);
    }
}
