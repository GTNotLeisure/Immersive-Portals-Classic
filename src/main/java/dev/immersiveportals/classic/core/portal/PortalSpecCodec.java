// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.portal;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import dev.immersiveportals.classic.core.geom.AnnulusShape;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.geom.PenPath;
import dev.immersiveportals.classic.core.geom.PenShape;
import dev.immersiveportals.classic.core.geom.PolygonShape;
import dev.immersiveportals.classic.core.geom.Rect2D;
import dev.immersiveportals.classic.core.geom.RectShape;
import dev.immersiveportals.classic.core.geom.RectUnionShape;
import dev.immersiveportals.classic.core.geom.Shape2D;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;

public class PortalSpecCodec {

    public static final int VERSION = 1;

    public static final int MAX_SHAPE_ELEMENTS = 4096;
    public static final int MAX_DIMENSION_LENGTH = 256;

    private static final int SHAPE_RECT = 0;
    private static final int SHAPE_RECT_UNION = 1;
    private static final int SHAPE_POLYGON = 2;
    private static final int SHAPE_ANNULUS = 3;
    private static final int SHAPE_CYLINDER = 4;
    private static final int SHAPE_FRAMELESS = 5;
    private static final int SHAPE_PEN = 6;

    private PortalSpecCodec() {}

    /**
     * Small, display-only outline for tools carried beyond the source world's tracking range.
     */
    public static final int MAX_PREVIEW_BYTES = 2048;

    public static byte[] encodePreview(Shape2D shape) {
        var bytes = new ByteArrayOutputStream(64);
        try (var out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            writeShape(out, shape);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.size() <= MAX_PREVIEW_BYTES ? bytes.toByteArray() : new byte[0];
    }

    public static Shape2D decodePreview(byte[] data) {
        if (data.length < 2 || data.length > MAX_PREVIEW_BYTES) return null;
        try (var in = new DataInputStream(new ByteArrayInputStream(data))) {
            if (in.readUnsignedByte() != VERSION) return null;
            var shape = readShape(in);
            var b = shape.bounds();
            if (in.available() != 0 || !(b.area() > 0)
                || Math.abs(b.centerU()) > 1024
                || Math.abs(b.centerV()) > 1024
                || !Double.isFinite(b.area())) return null;
            return shape;
        } catch (IOException | RuntimeException invalid) {
            return null;
        }
    }

    public static byte[] encode(PortalSpec spec) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(160);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeByte(VERSION);
            writeUuid(out, spec.group());
            out.writeByte(
                spec.role()
                    .ordinal());
            writeVec(out, spec.origin());
            writeQuat(out, spec.orientation());
            writeShape(out, spec.shape());
            out.writeUTF(spec.targetDimension());
            writeVec(out, spec.exitOrigin());
            writeQuat(out, spec.rotation());
            out.writeDouble(spec.scale());
            out.writeInt(spec.flags());
            out.writeBoolean(spec.owner() != null);
            if (spec.owner() != null) {
                writeUuid(out, spec.owner());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    public static PortalSpec decode(byte[] data) {
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
            int version = in.readUnsignedByte();
            if (version < 1 || version > VERSION) {
                throw new IllegalArgumentException("unsupported portal format version " + version);
            }
            UUID group = readUuid(in);
            int roleIndex = in.readUnsignedByte();
            GroupRole[] roles = GroupRole.values();
            if (roleIndex >= roles.length) {
                throw new IllegalArgumentException("bad role " + roleIndex);
            }
            Vec3D origin = readVec(in);
            Quat orientation = readQuat(in);
            Shape2D shape = readShape(in);
            String target = in.readUTF();
            if (target.isEmpty() || target.length() > MAX_DIMENSION_LENGTH) {
                throw new IllegalArgumentException("bad dimension id");
            }
            Vec3D exit = readVec(in);
            Quat rotation = readQuat(in);
            double scale = in.readDouble();
            int flags = in.readInt();
            UUID owner = in.readBoolean() ? readUuid(in) : null;
            if (in.available() != 0) throw new IllegalArgumentException("trailing portal data");
            return new PortalSpec(
                group,
                roles[roleIndex],
                origin,
                orientation,
                shape,
                target,
                exit,
                rotation,
                scale,
                flags,
                owner);
        } catch (IOException e) {
            throw new IllegalArgumentException("truncated portal data", e);
        } catch (RuntimeException e) {
            if (e instanceof IllegalArgumentException) {
                throw e;
            }
            throw new IllegalArgumentException("corrupt portal data", e);
        }
    }

    public static String encodeText(PortalSpec spec) {
        return Base64.getEncoder()
            .withoutPadding()
            .encodeToString(encode(spec));
    }

    public static PortalSpec decodeText(String text) {
        return decode(
            Base64.getDecoder()
                .decode(text));
    }

    private static void writeUuid(DataOutputStream out, UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits());
        out.writeLong(id.getLeastSignificantBits());
    }

    private static UUID readUuid(DataInputStream in) throws IOException {
        return new UUID(in.readLong(), in.readLong());
    }

    private static void writeVec(DataOutputStream out, Vec3D v) throws IOException {
        out.writeDouble(v.x());
        out.writeDouble(v.y());
        out.writeDouble(v.z());
    }

    private static Vec3D readVec(DataInputStream in) throws IOException {
        return new Vec3D(in.readDouble(), in.readDouble(), in.readDouble());
    }

    private static void writeQuat(DataOutputStream out, Quat q) throws IOException {
        out.writeDouble(q.w());
        out.writeDouble(q.x());
        out.writeDouble(q.y());
        out.writeDouble(q.z());
    }

    private static Quat readQuat(DataInputStream in) throws IOException {
        Quat q = new Quat(in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble());
        if (!(q.normSquared() > 1.0e-12) || !Double.isFinite(q.normSquared())) {
            throw new IllegalArgumentException("bad quaternion");
        }
        return q.normalized();
    }

    private static void writeShape(DataOutputStream out, Shape2D shape) throws IOException {
        if (shape instanceof RectShape r) {
            out.writeByte(SHAPE_RECT);
            writeRect(out, r.rect());
        } else if (shape instanceof RectUnionShape u) {
            out.writeByte(SHAPE_RECT_UNION);
            out.writeInt(
                u.parts()
                    .size());
            for (Rect2D p : u.parts()) {
                writeRect(out, p);
            }
        } else if (shape instanceof AnnulusShape ring) {
            out.writeByte(SHAPE_ANNULUS);
            writeRect(out, ring.bounds());
            out.writeDouble(ring.innerRatio());
        } else if (shape instanceof CylinderShape cylinder) {
            out.writeByte(SHAPE_CYLINDER);
            writeRect(out, cylinder.bounds());
            out.writeDouble(cylinder.angleRadians());
        } else if (shape instanceof FramelessShape opening) {
            out.writeByte(SHAPE_FRAMELESS);
            writeRect(out, opening.bounds());
            out.writeByte(opening.range());
            out.writeBoolean(opening.centered());
            out.writeBoolean(opening.mounted());
            out.writeBoolean(opening.exitMounted());
        } else if (shape instanceof PenShape pen) {
            out.writeByte(SHAPE_PEN);
            writeRect(out, pen.domain());
            pen.path()
                .write(out);
        } else if (shape instanceof PolygonShape p) {
            out.writeByte(SHAPE_POLYGON);
            double[] c = p.coordinates();
            out.writeInt(c.length / 2);
            for (double d : c) {
                out.writeDouble(d);
            }
        } else {
            throw new IllegalArgumentException("unknown shape " + shape.kind());
        }
    }

    private static Shape2D readShape(DataInputStream in) throws IOException {
        int kind = in.readUnsignedByte();
        switch (kind) {
            case SHAPE_RECT:
                return new RectShape(readRect(in));
            case SHAPE_RECT_UNION: {
                int n = in.readInt();
                checkCount(n, 1);
                List<Rect2D> parts = new ArrayList<>(n);
                for (int i = 0; i < n; i++) {
                    parts.add(readRect(in));
                }
                return RectUnionShape.of(parts);
            }
            case SHAPE_ANNULUS:
                return new AnnulusShape(readRect(in), in.readDouble());
            case SHAPE_CYLINDER:
                return new CylinderShape(readRect(in), in.readDouble());
            case SHAPE_FRAMELESS:
                return new FramelessShape(
                    readRect(in),
                    in.readUnsignedByte(),
                    in.readBoolean(),
                    in.readBoolean(),
                    in.readBoolean());
            case SHAPE_PEN: {
                var domain = readRect(in);
                return new PenShape(PenPath.read(in), domain);
            }
            case SHAPE_POLYGON: {
                int n = in.readInt();
                checkCount(n, 3);
                double[] c = new double[n * 2];
                for (int i = 0; i < c.length; i++) {
                    c[i] = in.readDouble();
                    if (!Double.isFinite(c[i])) {
                        throw new IllegalArgumentException("non-finite vertex");
                    }
                }
                return PolygonShape.of(c);
            }
            default:
                throw new IllegalArgumentException("unknown shape kind " + kind);
        }
    }

    private static void checkCount(int n, int min) {
        if (n < min || n > MAX_SHAPE_ELEMENTS) {
            throw new IllegalArgumentException("bad shape element count " + n);
        }
    }

    private static void writeRect(DataOutputStream out, Rect2D r) throws IOException {
        out.writeDouble(r.minU());
        out.writeDouble(r.minV());
        out.writeDouble(r.maxU());
        out.writeDouble(r.maxV());
    }

    private static Rect2D readRect(DataInputStream in) throws IOException {
        double a = in.readDouble(), b = in.readDouble(), c = in.readDouble(), d = in.readDouble();
        if (!Double.isFinite(a) || !Double.isFinite(b) || !Double.isFinite(c) || !Double.isFinite(d)) {
            throw new IllegalArgumentException("non-finite rect");
        }
        return new Rect2D(a, b, c, d);
    }
}
