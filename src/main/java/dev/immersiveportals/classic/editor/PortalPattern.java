package dev.immersiveportals.classic.editor;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import dev.immersiveportals.classic.core.geom.AnnulusShape;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.geom.PenPath;
import dev.immersiveportals.classic.core.geom.PenShape;
import dev.immersiveportals.classic.core.geom.PolygonShape;
import dev.immersiveportals.classic.core.geom.Rect2D;
import dev.immersiveportals.classic.core.geom.RectShape;
import dev.immersiveportals.classic.core.geom.Shape2D;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.ByteBufOutputStream;

public record PortalPattern(Form form, List<Point> points, int parameter, PenPath path) {

    public static final int GRID = PenPath.GRID;
    public static final int MAX_POINTS = PenPath.MAX_KNOTS;
    protected static final int MAX_BYTES = 1 + PenPath.MAX_BYTES;
    private static final int PEN = 128;

    public enum Form {

        RECTANGLE,
        ELLIPSE,
        ARCH,
        DIAMOND,
        OCTAGON,
        CUSTOM,
        RING,
        ARC,
        CYLINDER,
        FRAMELESS;

        public int initial() {
            return switch (this) {
                case RING -> 45;
                case ARC -> 120;
                case CYLINDER -> 360;
                case FRAMELESS -> 6;
                default -> 0;
            };
        }

        public boolean accepts(int value) {
            return switch (this) {
                case RING -> value >= 1 && value <= 99;
                case ARC -> value != 0 && value > -360 && value < 360;
                case CYLINDER -> value == -360 || value == 360;
                case FRAMELESS -> value >= 3 && value <= 12;
                default -> value == 0;
            };
        }

        public String key() {
            return "shape." + name().toLowerCase(Locale.ROOT);
        }
    }

    public record Point(int u, int v) {

        public Point {
            if (u < 0 || u > GRID || v < 0 || v > GRID) throw new IllegalArgumentException("Outside the shape grid");
        }
    }

    public PortalPattern(Form form, List<Point> points) {
        this(form, points, form.initial());
    }

    public PortalPattern(Form form, List<Point> points, int parameter) {
        this(form, points, parameter, null);
    }

    public static PortalPattern pen(PenPath path) {
        return new PortalPattern(Form.CUSTOM, List.of(), 0, Objects.requireNonNull(path));
    }

    public PortalPattern {
        Objects.requireNonNull(form);
        if (!form.accepts(parameter)) throw new IllegalArgumentException("Invalid shape parameter");
        points = List.copyOf(points);
        if (path != null) {
            if (form != Form.CUSTOM || !points.isEmpty()) throw new IllegalArgumentException("Invalid path form");
        } else if (form == Form.CUSTOM ? !simple(points) : !points.isEmpty()) {
            throw new IllegalArgumentException("Expected a simple portal outline");
        }
    }

    public static PortalPattern preset(Form form) {
        return new PortalPattern(form, List.of());
    }

    /**
     * Identifies which built-in shape preset (or {@link Form#CUSTOM}) matches an existing portal shape.
     */
    public static Form recognize(Shape2D shape) {
        if (shape instanceof PenShape) return Form.CUSTOM;
        if (shape instanceof RectShape) return Form.RECTANGLE;
        if (shape instanceof FramelessShape) return Form.FRAMELESS;
        if (shape instanceof AnnulusShape) return Form.RING;
        if (shape instanceof CylinderShape cylinder) return cylinder.closed() ? Form.CYLINDER : Form.ARC;
        if (shape instanceof PolygonShape poly) {
            Rect2D box = poly.bounds();
            for (Form preset : new Form[] { Form.DIAMOND, Form.OCTAGON, Form.ARCH, Form.ELLIPSE }) {
                if (matchesPreset(poly, (PolygonShape) preset(preset).shape(box), box)) {
                    return preset;
                }
            }
            return Form.CUSTOM;
        }
        return Form.RECTANGLE;
    }

    private static boolean matchesPreset(PolygonShape actual, PolygonShape expected, Rect2D box) {
        int n = actual.vertexCount();
        if (n != expected.vertexCount()) return false;
        double w = Math.max(1e-6, box.width());
        double h = Math.max(1e-6, box.height());
        var a = actual.vertices();
        var e = expected.vertices();
        for (int shift = 0; shift < n; shift++) {
            boolean match = true;
            for (int i = 0; i < n; i++) {
                var va = a.get(i);
                var ve = e.get((i + shift) % n);
                if (Math.abs(va.u() - ve.u()) > w * 0.035 || Math.abs(va.v() - ve.v()) > h * 0.035) {
                    match = false;
                    break;
                }
            }
            if (match) return true;
        }
        return false;
    }

    public static PortalPattern parse(String argument) {
        int split = argument.indexOf('=');
        var key = split < 0 ? argument : argument.substring(0, split);
        var form = Form.valueOf(key.toUpperCase(Locale.ROOT));
        if (split < 0) return preset(form);
        if (form.initial() == 0) throw new IllegalArgumentException("No parameter for " + form);
        return new PortalPattern(form, List.of(), Integer.parseInt(argument.substring(split + 1)));
    }

    private static int side(Point a, Point b, Point p) {
        return (b.u - a.u) * (p.v - a.v) - (b.v - a.v) * (p.u - a.u);
    }

    private static boolean overlaps(int a, int b, int c, int d) {
        return Math.max(Math.min(a, b), Math.min(c, d)) <= Math.min(Math.max(a, b), Math.max(c, d));
    }

    /**
     * Exact integer predicates reject pinches, doubled-back edges and non-adjacent intersections.
     */
    public static boolean simple(List<Point> points) {
        int count = points.size();
        if (count < 3 || count > MAX_POINTS) return false;
        int area = 0;
        for (int i = 0; i < count; i++) {
            var a = points.get(i);
            var b = points.get((i + 1) % count);
            var next = points.get((i + 2) % count);
            if (a.equals(b)) return false;
            if (side(a, b, next) == 0 && (b.u - a.u) * (next.u - b.u) + (b.v - a.v) * (next.v - b.v) <= 0) return false;
            area += a.u * b.v - b.u * a.v;
            for (int j = i + 2; j < count; j++) {
                if (i == 0 && j == count - 1) continue;
                var c = points.get(j);
                var d = points.get((j + 1) % count);
                if (overlaps(a.u, b.u, c.u, d.u) && overlaps(a.v, b.v, c.v, d.v)
                    && side(a, b, c) * side(a, b, d) <= 0
                    && side(c, d, a) * side(c, d, b) <= 0) return false;
            }
        }
        return area != 0;
    }

    public Shape2D reshape(Shape2D current) {
        if (path != null && current instanceof PenShape pen) return shape(pen.domain());
        if (form == Form.FRAMELESS && current instanceof FramelessShape door)
            return new FramelessShape(door.bounds(), parameter, door.centered(), door.mounted(), door.exitMounted());
        return shape(current.bounds());
    }

    public Shape2D shape(Rect2D box) {
        if (path != null) return new PenShape(path, box);
        double u = box.width() * .5, v = box.height() * .5;
        if (form == Form.RECTANGLE) return new RectShape(box);
        if (form == Form.FRAMELESS) return new FramelessShape(box, parameter, true, false, false);
        if (form == Form.RING) return new AnnulusShape(box, parameter / 100.0);
        if (form == Form.ARC || form == Form.CYLINDER) return new CylinderShape(box, Math.toRadians(parameter));
        var centered = switch (form) {
            case ELLIPSE -> PolygonShape.ellipse(box.width(), box.height(), 48);
            case ARCH -> arch(u, v);
            case DIAMOND -> PolygonShape.of(new double[] { -u, 0, 0, -v, u, 0, 0, v });
            case OCTAGON -> PolygonShape.of(
                new double[] { -u, -.55 * v, -.55 * u, -v, .55 * u, -v, u, -.55 * v, u, .55 * v, .55 * u, v, -.55 * u,
                    v, -u, .55 * v });
            case CUSTOM -> {
                double[] vertices = new double[points.size() * 2];
                int index = 0;
                for (var point : points) {
                    vertices[index++] = box.width() * point.u / GRID - u;
                    vertices[index++] = box.height() * point.v / GRID - v;
                }
                yield PolygonShape.of(vertices);
            }
            default -> throw new IllegalStateException(form.name());
        };
        return box.centerU() == 0 && box.centerV() == 0 ? centered : centered.translated(box.centerU(), box.centerV());
    }

    private static PolygonShape arch(double halfWidth, double halfHeight) {
        int segments = 24;
        double rise = Math.min(halfWidth, halfHeight);
        double[] vertices = new double[6 + 2 * segments];
        vertices[0] = -halfWidth;
        vertices[1] = -halfHeight;
        vertices[2] = halfWidth;
        vertices[3] = -halfHeight;
        for (int i = 0; i <= segments; i++) {
            double angle = Math.PI * i / segments;
            vertices[4 + 2 * i] = Math.cos(angle) * halfWidth;
            vertices[5 + 2 * i] = halfHeight - rise + Math.sin(angle) * rise;
        }
        return PolygonShape.of(vertices);
    }

    public void write(ByteBuf buffer) {
        if (path != null) {
            buffer.writeByte(PEN);
            try {
                path.write(new ByteBufOutputStream(buffer));
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
            return;
        }
        buffer.writeByte(form.ordinal());
        if (form.initial() != 0) buffer.writeShort(parameter);
        for (var point : points) buffer.writeByte(point.u)
            .writeByte(point.v);
    }

    /**
     * Optional trailing update payload. Consume only a single valid shape and no unbounded arrays.
     */
    public static PortalPattern read(ByteBuf buffer) {
        int size = buffer.readableBytes();
        if (size < 1 || size > MAX_BYTES) return null;
        int id = buffer.readUnsignedByte();
        if (id == PEN) {
            try {
                var path = PenPath.read(new ByteBufInputStream(buffer));
                return buffer.isReadable() ? null : pen(path);
            } catch (IOException | IllegalArgumentException | IndexOutOfBoundsException invalid) {
                return null;
            }
        }
        if (size > 1 + MAX_POINTS * 2 || (size & 1) == 0) return null;
        var forms = Form.values();
        if (id >= forms.length) return null;
        if (forms[id].initial() != 0) {
            if (size != 3) return null;
            int value = buffer.readShort();
            return forms[id].accepts(value) ? new PortalPattern(forms[id], List.of(), value) : null;
        }
        if (forms[id] != Form.CUSTOM) return size == 1 ? preset(forms[id]) : null;
        var points = new ArrayList<Point>(size / 2);
        while (buffer.isReadable()) {
            int u = buffer.readUnsignedByte(), v = buffer.readUnsignedByte();
            if (u > GRID || v > GRID) return null;
            points.add(new Point(u, v));
        }
        return simple(points) ? new PortalPattern(forms[id], points) : null;
    }
}
