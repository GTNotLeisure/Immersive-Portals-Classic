package dev.immersiveportals.classic.editor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;

import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.GL11;

import cpw.mods.fml.relauncher.Side;
import cpw.mods.fml.relauncher.SideOnly;
import dev.immersiveportals.classic.client.render.PortalOutline;
import dev.immersiveportals.classic.core.geom.AnnulusShape;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.geom.PenPath;
import dev.immersiveportals.classic.core.geom.PenPath.Knot;
import dev.immersiveportals.classic.core.geom.PenShape;
import dev.immersiveportals.classic.core.geom.PolygonShape;
import dev.immersiveportals.classic.core.geom.Rect2D;
import dev.immersiveportals.classic.core.geom.RectShape;
import dev.immersiveportals.classic.core.geom.Shape2D;
import dev.immersiveportals.classic.core.geom.Vec2D;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.editor.PortalPattern.Form;
import dev.immersiveportals.classic.editor.PortalPattern.Point;

@SideOnly(Side.CLIENT)
public class ShapeCanvas extends Gui {

    private static final int GRID = PortalPattern.GRID;
    private static final int WIDTH = 158;
    private static final int HEIGHT = 120;
    private Rect2D box;
    private double scale;
    private double left;
    private double bottom;
    private final Shape2D initial;
    private final List<Knot> knots = new ArrayList<>();
    private final List<Stroke> strokes = new ArrayList<>();
    private int open;
    private boolean evenOdd;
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
    private Knot original;
    private Grip grip;
    private boolean rotating;
    private Vec2D keyboardCursor;
    private int keyboardIndex = -1;

    private enum Grip {
        ANCHOR,
        IN,
        OUT,
        DRAW
    }

    private record Stroke(int from, int to, double[] samples) {}

    private record Edge(Stroke stroke, double t) {}

    private record Edit(Form form, int parameter, List<Knot> knots, int open, boolean evenOdd, Vec2D cursor,
        boolean original) {}

    public ShapeCanvas(Shape2D current, double width, double height) {
        var bounds = current.bounds();
        initial = current.scaled(width / bounds.width(), height / bounds.height());
        fit(initial.bounds());
        reset();
    }

    private void fit(Rect2D domain) {
        box = domain;
        scale = Math.min((WIDTH - 14) / box.width(), (HEIGHT - 14) / box.height());
        left = (WIDTH - box.width() * scale) / 2;
        bottom = (HEIGHT + box.height() * scale) / 2;
    }

    private void reset() {
        release();
        keyboardIndex = -1;
        draft = null;
        knots.clear();
        open = 0;
        evenOdd = true;
        parameter = 0;
        selected = switch (initial) {
            case CylinderShape cylinder -> cylinder.closed() ? Form.CYLINDER : Form.ARC;
            case AnnulusShape ignored -> Form.RING;
            case FramelessShape door -> Form.FRAMELESS.accepts(door.range()) ? Form.FRAMELESS : null;
            case RectShape ignored -> Form.RECTANGLE;
            case PenShape pen -> {
                knots.addAll(pen.path().knots());
                evenOdd = pen.path().evenOdd();
                yield Form.CUSTOM;
            }
            case PolygonShape polygon -> recognize(polygon);
            default -> null;
        };
        if (!knots.isEmpty()) open = -1;
        keyboardCursor = knots.isEmpty() ? new Vec2D(GRID / 2, GRID / 2) : anchor(0);
        rebuild();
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
        for (var point : grid) knots.add(Knot.corner(point.u(), point.v(), knots.isEmpty()));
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
        return drag(x, y, GuiScreen.isShiftKeyDown(), alt());
    }

    protected boolean drag(int x, int y, boolean shift, boolean alt) {
        if (rotating) {
            yaw = Math.IEEEremainder(yaw + (x - grab) * .025, 2 * Math.PI);
            pitch = Math.max(-1.48, Math.min(1.48, pitch + (y - grabY) * .018));
            grab = x;
            grabY = y;
            return true;
        }
        if (grabbedPoint < 0) return false;
        if (grip == Grip.DRAW && Math.abs(x - grab) + Math.abs(y - grabY) < 2) return true;
        double du = (x - grab) * GRID / (box.width() * scale);
        double dv = (grabY - y) * GRID / (box.height() * scale);
        Knot next;
        if (grip == Grip.ANCHOR) {
            var start = new Vec2D(original.u(), original.v());
            var end = new Vec2D(clamp(original.u() + Math.rint(du)), clamp(original.v() + Math.rint(dv)));
            next = move(original, shift ? constrain(start, end) : end);
        } else {
            boolean incoming = grip == Grip.IN;
            if (grip != Grip.DRAW) {
                var handle = visibleHandle(original, grip);
                du += handle.u() - original.u();
                dv += handle.v() - original.v();
            }
            if (shift) {
                var direction = constrain(new Vec2D(0, 0), new Vec2D(du, dv));
                du = direction.u();
                dv = direction.v();
            }
            next = handle(original, du, dv, incoming, grip == Grip.DRAW, alt && grip != Grip.DRAW);
        }
        if (next.equals(knots.get(grabbedPoint))) return true;
        if (!dragRecorded) remember();
        dragRecorded = true;
        knots.set(grabbedPoint, next);
        keyboardCursor = anchor(grabbedPoint);
        update();
        return true;
    }

    public void release() {
        dragRecorded = false;
        rotating = false;
        grabbedPoint = -1;
        original = null;
        grip = null;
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
        return knots.size();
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
        history.addLast(
            new Edit(selected, parameter, List.copyOf(knots), open, evenOdd, keyboardCursor, preview == initial));
    }

    public boolean canUndo() {
        return !history.isEmpty();
    }

    public void undo() {
        var edit = history.pollLast();
        if (edit == null) return;
        keyboardIndex = -1;
        release();
        selected = edit.form();
        parameter = edit.parameter();
        knots.clear();
        knots.addAll(edit.knots());
        open = edit.open();
        evenOdd = edit.evenOdd();
        keyboardCursor = edit.cursor();
        if (edit.original()) {
            draft = null;
            rebuild();
            setPreview(initial);
        } else update();
    }

    private void update() {
        draft = null;
        if (selected != Form.CUSTOM) fit(initial.bounds());
        if (selected == null) {
            setPreview(initial);
            return;
        }
        PortalPattern pattern;
        if (selected == Form.CUSTOM) {
            rebuild();
            int closed = open < 0 ? count() : open;
            if (closed < 2) {
                setPreview(null);
                return;
            }
            try {
                var path = new PenPath(knots.subList(0, closed), evenOdd);
                if (closed != count() && preview != initial
                    && preview instanceof PenShape pen
                    && path.equals(pen.path())) return;
                pattern = PortalPattern.pen(path);
                setPreview(new PenShape(path, box));
            } catch (IllegalArgumentException invalid) {
                setPreview(null);
                return;
            }
            if (closed != count()) return;
        } else {
            pattern = new PortalPattern(selected, List.of(), parameter);
            setPreview(pattern.reshape(initial));
        }
        var bounds = preview.bounds();
        if (bounds.width() >= PortalEdit.MIN_SIZE && bounds.height() >= PortalEdit.MIN_SIZE) draft = pattern;
    }

    public boolean evenOdd() {
        return evenOdd;
    }

    public void toggleFill() {
        if (selected != Form.CUSTOM) return;
        release();
        remember();
        evenOdd = !evenOdd;
        update();
    }

    public boolean canNewContour() {
        return selected == Form.CUSTOM && open < 0 && count() + 2 <= PortalPattern.MAX_POINTS;
    }

    protected boolean drawing() {
        return open >= 0 && open < count();
    }

    public void newContour() {
        if (!canNewContour()) return;
        release();
        open = count();
    }

    private Vec2D anchor(int index) {
        var knot = knots.get(index);
        return new Vec2D(knot.u(), knot.v());
    }

    private static double clamp(double value) {
        return Math.max(0, Math.min(GRID, value));
    }

    private static double control(double value) {
        return Math.max(-2 * GRID, Math.min(3 * GRID, value));
    }

    private static boolean alt() {
        return Keyboard.isKeyDown(Keyboard.KEY_LMENU) || Keyboard.isKeyDown(Keyboard.KEY_RMENU);
    }

    private Vec2D cursor(int x, int y) {
        double u = (x - left) * GRID / (box.width() * scale);
        double v = (bottom - y) * GRID / (box.height() * scale);
        if (u < -1 || u > GRID + 1 || v < -1 || v > GRID + 1) return null;
        return new Vec2D(Math.round(clamp(u)), Math.round(clamp(v)));
    }

    private Vec2D constrain(Vec2D start, Vec2D end) {
        double dx = (end.u() - start.u()) * box.width();
        double dy = (end.v() - start.v()) * box.height();
        double x = Math.abs(dx), y = Math.abs(dy);
        if (x < y * (Math.sqrt(2) - 1)) return new Vec2D(start.u(), end.v());
        if (y < x * (Math.sqrt(2) - 1)) return new Vec2D(end.u(), start.v());
        double distance = (x + y) * .5;
        return new Vec2D(
            start.u() + Math.copySign(distance, dx) / box.width(),
            start.v() + Math.copySign(distance, dy) / box.height());
    }

    private static double limit(double base, double delta, double min, double max) {
        return delta > 0 ? Math.min(1, (max - base) / delta) : delta < 0 ? Math.min(1, (min - base) / delta) : 1;
    }

    private static double reach(Knot p, double du, double dv) {
        return Math.min(limit(p.u(), du, -2 * GRID, 3 * GRID), limit(p.v(), dv, -2 * GRID, 3 * GRID));
    }

    private static Knot move(Knot point, Vec2D end) {
        double du = end.u() - point.u(), dv = end.v() - point.v();
        double factor = Math.min(limit(point.u(), du, 0, GRID), limit(point.v(), dv, 0, GRID));
        du *= factor;
        dv *= factor;
        return new Knot(
            clamp(point.u() + du),
            clamp(point.v() + dv),
            control(point.inU() + du),
            control(point.inV() + dv),
            control(point.outU() + du),
            control(point.outV() + dv),
            point.move(),
            point.smooth());
    }

    private static Knot handle(Knot p, double du, double dv, boolean incoming, boolean draw, boolean split) {
        boolean smooth = !split && (draw || p.smooth());
        double farU = incoming ? p.outU() : p.inU();
        double farV = incoming ? p.outV() : p.inV();
        double factor = reach(p, du, dv);
        if (smooth) {
            double length = Math.hypot(du, dv);
            double opposite = draw || length == 0 ? 1 : Math.hypot(farU - p.u(), farV - p.v()) / length;
            opposite *= reach(p, -du * opposite, -dv * opposite);
            if (draw) factor = opposite = Math.min(factor, opposite);
            farU = control(p.u() - du * opposite);
            farV = control(p.v() - dv * opposite);
        }
        double u = control(p.u() + du * factor), v = control(p.v() + dv * factor);
        return incoming ? new Knot(p.u(), p.v(), u, v, farU, farV, p.move(), smooth)
            : new Knot(p.u(), p.v(), farU, farV, u, v, p.move(), smooth);
    }

    private void begin(int index, Grip mode, int x, int y) {
        keyboardIndex = -1;
        grab = x;
        grabY = y;
        grabbedPoint = index;
        grip = mode;
        original = knots.get(index);
        keyboardCursor = anchor(index);
    }

    private Vec2D placement(Vec2D point, boolean shift) {
        if (!drawing() || !shift) return point;
        var to = move(knots.getLast(), constrain(anchor(count() - 1), point));
        return new Vec2D(to.u(), to.v());
    }

    private void append(Vec2D point) {
        if (drawing() && anchor(count() - 1).equals(point)) return;
        if (!drawing() && count() + 2 > PortalPattern.MAX_POINTS) return;
        remember();
        selected = Form.CUSTOM;
        parameter = 0;
        if (open < 0) open = count();
        keyboardCursor = point;
        knots.add(Knot.corner(point.u(), point.v(), open == count()));
        update();
    }

    private void closeContour() {
        if (open < 0 || count() - open < 2) return;
        remember();
        keyboardCursor = anchor(open);
        open = -1;
        update();
    }

    private void delete(int index) {
        release();
        remember();
        keyboardCursor = anchor(index);
        int start = index;
        while (!knots.get(start)
            .move()) start--;
        int end = index + 1;
        while (end < count() && !knots.get(end)
            .move()) end++;
        if (start != open && end - start == 2) {
            knots.subList(start, end)
                .clear();
            if (open > start) open -= 2;
        } else {
            knots.remove(index);
            if (index == start && index + 1 < end) {
                var next = knots.get(index);
                knots.set(
                    index,
                    new Knot(
                        next.u(),
                        next.v(),
                        next.inU(),
                        next.inV(),
                        next.outU(),
                        next.outV(),
                        true,
                        next.smooth()));
            }
            if (open > index) open--;
        }
        if (knots.isEmpty()) open = 0;
        else if (open == count()) open = -1;
        update();
    }

    private Vec2D visibleHandle(Knot knot, Grip grip) {
        double du = (grip == Grip.IN ? knot.inU() : knot.outU()) - knot.u();
        double dv = (grip == Grip.IN ? knot.inV() : knot.outV()) - knot.v();
        double dx = du * box.width() * scale / GRID;
        double dy = -dv * box.height() * scale / GRID;
        double factor = Math.min(limit(x(knot.u()), dx, 3, WIDTH - 3), limit(y(knot.v()), dy, 3, HEIGHT - 3));
        return new Vec2D(knot.u() + du * factor, knot.v() + dv * factor);
    }

    private int nearest(double mouseX, double mouseY, Grip mode) {
        double limit = 7.84;
        int closest = -1;
        for (int i = count() - 1; i >= 0; i--) {
            var knot = knots.get(i);
            var point = mode == Grip.ANCHOR ? anchor(i) : visibleHandle(knot, mode);
            if (mode != Grip.ANCHOR && point.u() == knot.u() && point.v() == knot.v()) continue;
            double dx = x(point.u()) - mouseX, dy = y(point.v()) - mouseY;
            double distance = dx * dx + dy * dy;
            if (distance < limit) {
                limit = distance;
                closest = i;
            }
        }
        return closest;
    }

    private boolean contact(int index) {
        return index >= 0 && open >= 0 && index != open && (index < open || index < count() - 1);
    }

    private int place(Vec2D point, int index, double mouseX, double mouseY, boolean shift) {
        boolean contact = contact(index);
        if (index >= 0 && !contact) {
            keyboardCursor = anchor(index);
            if (index == open) closeContour();
            return -1;
        }
        if (count() >= PortalPattern.MAX_POINTS) return -1;
        if (!contact && selected == Form.CUSTOM && open != count()) {
            var edge = nearestEdge(mouseX, mouseY);
            if (edge != null) return insert(edge);
        }
        int before = count();
        if (contact) append(anchor(index));
        else if (point != null) append(placement(point, shift));
        return count() > before ? before : -1;
    }

    public boolean click(int x, int y, int button) {
        return click(x, y, button, GuiScreen.isCtrlKeyDown(), GuiScreen.isShiftKeyDown(), alt());
    }

    protected boolean click(int x, int y, int button, boolean ctrl, boolean shift, boolean alt) {
        release();
        if (x < 0 || y < 0 || x >= WIDTH || y >= HEIGHT) return false;
        keyboardIndex = -1;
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
        int index = selected == Form.CUSTOM ? nearest(x, y, Grip.ANCHOR) : -1;
        if (button == 1 && selected == Form.CUSTOM) {
            if (index >= 0) delete(index);
            else undo();
            return true;
        }
        if (button != 0) return true;
        if (selected == Form.CUSTOM && (ctrl || alt)) {
            if (index >= 0) {
                begin(index, ctrl ? Grip.ANCHOR : Grip.DRAW, x, y);
                if (!ctrl && alt) {
                    remember();
                    dragRecorded = true;
                    knots.set(index, Knot.corner(original.u(), original.v(), original.move()));
                    update();
                }
            } else {
                int incoming = nearest(x, y, Grip.IN);
                int outgoing = nearest(x, y, Grip.OUT);
                if (incoming >= 0) begin(incoming, Grip.IN, x, y);
                else if (outgoing >= 0) begin(outgoing, Grip.OUT, x, y);
            }
            return true;
        }
        if (index >= 0 && index != open && !contact(index)) {
            begin(index, Grip.DRAW, x, y);
            return true;
        }
        int added = place(cursor(x, y), index, x, y, shift);
        if (added >= 0) {
            begin(added, Grip.DRAW, x, y);
            dragRecorded = true;
        }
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
        int index = keyboardIndex;
        if (index < 0) {
            for (int i = count() - 1; i >= 0; i--) {
                if (anchor(i).equals(keyboardCursor)) {
                    index = i;
                    break;
                }
            }
        }
        if (dx != 0 || dy != 0) {
            int step = shift ? 4 : 1;
            var next = new Vec2D(clamp(keyboardCursor.u() + step * dx), clamp(keyboardCursor.v() + step * dy));
            if (ctrl && selected == Form.CUSTOM && index >= 0) {
                if (!next.equals(keyboardCursor)) {
                    remember();
                    knots.set(index, move(knots.get(index), next));
                    update();
                }
            } else keyboardIndex = -1;
            keyboardCursor = next;
            return true;
        }
        if (key == Keyboard.KEY_PRIOR || key == Keyboard.KEY_NEXT) {
            if (!knots.isEmpty()) {
                keyboardIndex = index < 0 ? 0 : Math.floorMod(index + (key == Keyboard.KEY_NEXT ? 1 : -1), count());
                keyboardCursor = anchor(keyboardIndex);
            }
            return true;
        }
        if (place) {
            if (!Keyboard.isRepeatEvent()) {
                keyboardIndex = -1;
                place(keyboardCursor, index, x(keyboardCursor.u()), y(keyboardCursor.v()), shift);
            }
            return true;
        }
        if (key == Keyboard.KEY_DELETE && selected == Form.CUSTOM && index >= 0) {
            keyboardIndex = -1;
            delete(index);
            return true;
        }
        return false;
    }

    public String coordinates() {
        return (keyboardIndex < 0 ? "" : "#" + (keyboardIndex + 1) + " ") + PortalReport.number(keyboardCursor.u())
            + ", "
            + PortalReport.number(keyboardCursor.v());
    }

    private void rebuild() {
        if (initial instanceof PenShape pen) fit(pen.domain());
        strokes.clear();
        int start = 0;
        for (int i = 0; i < count(); i++) {
            if (knots.get(i)
                .move()) start = i;
            int next = i + 1;
            if (next == count() || knots.get(next)
                .move()) {
                if (start == open) continue;
                next = start;
            }
            strokes.add(new Stroke(i, next, sample(knots.get(i), knots.get(next))));
        }
    }

    private double[] sample(Knot a, Knot b) {
        double[] samples = new double[66];
        for (int i = 0; i < samples.length; i += 2) {
            var point = PenPath.at(a, b, (double) i / (samples.length - 2));
            samples[i] = x(point.u());
            samples[i + 1] = y(point.v());
        }
        return samples;
    }

    private Edge nearestEdge(double mouseX, double mouseY) {
        Stroke closest = null;
        double best = 9;
        double t = 0;
        for (var stroke : strokes) {
            var samples = stroke.samples();
            for (int i = 2; i < samples.length; i += 2) {
                double dx = samples[i] - samples[i - 2], dy = samples[i + 1] - samples[i - 1];
                double length = dx * dx + dy * dy;
                if (length == 0) continue;
                double u = mouseX - samples[i - 2], v = mouseY - samples[i - 1];
                double ratio = Math.max(0, Math.min(1, (u * dx + v * dy) / length));
                u -= ratio * dx;
                v -= ratio * dy;
                double d = u * u + v * v;
                if (d >= best) continue;
                best = d;
                closest = stroke;
                t = (i - 2 + ratio * 2) / (samples.length - 2);
            }
        }
        return closest == null || t <= 0 || t >= 1 ? null : new Edge(closest, t);
    }

    private static Vec2D mix(Vec2D a, Vec2D b, double t) {
        return new Vec2D(control(a.u() + (b.u() - a.u()) * t), control(a.v() + (b.v() - a.v()) * t));
    }

    private int insert(Edge edge) {
        int i = edge.stroke()
            .from(),
            j = edge.stroke()
                .to();
        var a = knots.get(i);
        var b = knots.get(j);
        double t = edge.t();
        var out = new Vec2D(a.outU(), a.outV());
        var in = new Vec2D(b.inU(), b.inV());
        var first = mix(anchor(i), out, t);
        var middle = mix(out, in, t);
        var last = mix(in, anchor(j), t);
        var left = mix(first, middle, t);
        var right = mix(middle, last, t);
        var point = mix(left, right, t);
        if (point.u() != clamp(point.u()) || point.v() != clamp(point.v())) return -1;
        remember();
        knots.set(i, new Knot(a.u(), a.v(), a.inU(), a.inV(), first.u(), first.v(), a.move(), a.smooth()));
        knots.set(j, new Knot(b.u(), b.v(), last.u(), last.v(), b.outU(), b.outV(), b.move(), b.smooth()));
        knots.add(i + 1, new Knot(point.u(), point.v(), left.u(), left.v(), right.u(), right.v(), false, true));
        if (open > i) open++;
        keyboardCursor = point;
        update();
        return i + 1;
    }

    private double x(double u) {
        return left + u * box.width() * scale / GRID;
    }

    private double y(double v) {
        return bottom - v * box.height() * scale / GRID;
    }

    public void draw(int x, int y, int mouseX, int mouseY, boolean focused) {
        drawRect(x, y, x + WIDTH, y + HEIGHT, EditorStyle.INSET);
        boolean custom = selected == Form.CUSTOM;
        var cursor = preview instanceof CylinderShape ? null
            : focused ? keyboardCursor : cursor(mouseX - x, mouseY - y);
        int color = custom && preview == null && open < 0 ? EditorStyle.RED : EditorStyle.MINT;
        GL11.glPushAttrib(
            GL11.GL_ENABLE_BIT | GL11.GL_CURRENT_BIT
                | GL11.GL_COLOR_BUFFER_BIT
                | GL11.GL_LINE_BIT
                | GL11.GL_SCISSOR_BIT);
        GL11.glPushMatrix();
        try {
            GL11.glTranslated(x, y, 0);
            if (custom) {
                var mc = Minecraft.getMinecraft();
                int factor = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight).getScaleFactor();
                GL11.glEnable(GL11.GL_SCISSOR_TEST);
                GL11.glScissor(x * factor, mc.displayHeight - (y + HEIGHT) * factor, WIDTH * factor, HEIGHT * factor);
            }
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
                if (!custom) {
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
            }
            if (custom && !knots.isEmpty()) drawPen(color, cursor, mouseX - x, mouseY - y, focused);
            if (cursor != null) {
                if (grabbedPoint < 0) marker(cursor.u(), cursor.v(), EditorStyle.GOLD);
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

    private void drawPen(int color, Vec2D cursor, int mouseX, int mouseY, boolean focused) {
        double mx = focused ? x(cursor.u()) : mouseX;
        double my = focused ? y(cursor.v()) : mouseY;
        boolean placing = grabbedPoint < 0 && !GuiScreen.isCtrlKeyDown() && !alt();
        int hover = focused && keyboardIndex >= 0 ? keyboardIndex : nearest(mx, my, Grip.ANCHOR);
        var edge = placing && hover < 0 && open != count() ? nearestEdge(mx, my) : null;
        GL11.glLineWidth(2);
        for (var stroke : strokes) {
            tint(edge != null && edge.stroke() == stroke ? EditorStyle.GOLD : color, 1);
            curve(stroke.samples());
        }
        if (placing && edge == null && cursor != null && drawing()) {
            var point = contact(hover) ? anchor(hover) : placement(cursor, GuiScreen.isShiftKeyDown());
            var end = hover == open ? knots.get(open) : Knot.corner(point.u(), point.v(), false);
            tint(EditorStyle.GOLD, .84F);
            curve(sample(knots.getLast(), end));
        }
        GL11.glLineWidth(1);
        GL11.glBegin(GL11.GL_LINES);
        for (var p : knots) {
            tint(p.smooth() ? EditorStyle.AQUA : EditorStyle.GOLD, .85F);
            GL11.glVertex2d(x(p.inU()), y(p.inV()));
            GL11.glVertex2d(x(p.u()), y(p.v()));
            GL11.glVertex2d(x(p.u()), y(p.v()));
            GL11.glVertex2d(x(p.outU()), y(p.outV()));
        }
        GL11.glEnd();
        for (var p : knots) {
            if (p.inU() != p.u() || p.inV() != p.v()) handleMarker(p, Grip.IN);
            if (p.outU() != p.u() || p.outV() != p.v()) handleMarker(p, Grip.OUT);
        }
        for (int i = 0; i < count(); i++) {
            var p = knots.get(i);
            marker(p.u(), p.v(), p.move() || i == grabbedPoint || i == hover ? EditorStyle.GOLD : EditorStyle.ICE);
        }
    }

    private void handleMarker(Knot knot, Grip mode) {
        var point = visibleHandle(knot, mode);
        marker(point.u(), point.v(), EditorStyle.AQUA);
    }

    private static void curve(double[] samples) {
        GL11.glBegin(GL11.GL_LINE_STRIP);
        for (int i = 0; i < samples.length; i += 2) GL11.glVertex2d(samples[i], samples[i + 1]);
        GL11.glEnd();
    }

    private void marker(double u, double v, int color) {
        double x = x(u), y = y(v);
        GL11.glBegin(GL11.GL_QUADS);
        tint(color, 1);
        GL11.glVertex2d(x - 1.6, y - 1.6);
        GL11.glVertex2d(x + 1.6, y - 1.6);
        GL11.glVertex2d(x + 1.6, y + 1.6);
        GL11.glVertex2d(x - 1.6, y + 1.6);
        GL11.glEnd();
    }

    private void vertex(double u, double v) {
        GL11.glVertex2d(WIDTH * .5 + (u - box.centerU()) * scale, HEIGHT * .5 - (v - box.centerV()) * scale);
    }

    private static void tint(int rgb, float alpha) {
        GL11.glColor4f((rgb >> 16 & 255) / 255F, (rgb >> 8 & 255) / 255F, (rgb & 255) / 255F, alpha);
    }
}
