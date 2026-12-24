package dev.immersiveportals.classic.frameless;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import io.netty.buffer.ByteBuf;

public record DoorSite(int dimension, int x, int y, int z, ForgeDirection face, ForgeDirection up, boolean mounted,
    double shiftX, double shiftZ, double shiftY, Quat rotation) {

    private static final int MOUNTED = 1;
    private static final int SHIFT_X = 2;
    private static final int SHIFT_Z = 4;
    private static final int FLOATING = 8;

    public DoorSite(int dimension, int x, int y, int z, ForgeDirection face, ForgeDirection up, boolean mounted,
        double shiftX, double shiftZ) {
        this(dimension, x, y, z, face, up, mounted, shiftX, shiftZ, 0, null);
    }

    public static DoorSite floating(int dimension, Frame3D frame) {
        var center = frame.origin();
        int x = (int) Math.floor(center.x()), y = (int) Math.floor(center.y()), z = (int) Math.floor(center.z());
        return new DoorSite(
            dimension,
            x,
            y,
            z,
            ForgeDirection.UNKNOWN,
            ForgeDirection.UNKNOWN,
            false,
            center.x() - (x + .5),
            center.z() - (z + .5),
            center.y() - (y + .5),
            frame.orientation());
    }

    public boolean floating() {
        return rotation != null;
    }

    public DoorSite(int dimension, int x, int y, int z, ForgeDirection face, ForgeDirection up, boolean mounted) {
        this(dimension, x, y, z, face, up, mounted, 0, 0);
    }

    public DoorSite {
        if (rotation != null) {
            if (mounted || face != ForgeDirection.UNKNOWN
                || up != ForgeDirection.UNKNOWN
                || !(Math.abs(shiftY) <= .5 && Math.abs(rotation.normSquared() - 1) < 1e-6))
                throw new IllegalArgumentException("Invalid floating frame");
        } else if (shiftY != 0 || face == ForgeDirection.UNKNOWN
            || up == ForgeDirection.UNKNOWN
            || axis(face).dot(axis(up)) != 0
            || face.offsetY == 0 && up != ForgeDirection.UP
            || face.offsetY != 0 && !mounted) throw new IllegalArgumentException("Invalid door axes");
        if (!(Math.abs(shiftX) <= .5 && Math.abs(shiftZ) <= .5)
            || mounted && (face.offsetX != 0 && shiftX != 0 || face.offsetZ != 0 && shiftZ != 0))
            throw new IllegalArgumentException("Invalid door offset");
        double centerX = x + .5 + shiftX, centerZ = z + .5 + shiftZ;
        x = (int) Math.floor(centerX);
        z = (int) Math.floor(centerZ);
        shiftX = centerX - (x + .5);
        shiftZ = centerZ - (z + .5);
    }

    public boolean valid() {
        return x >= -29999000 && x <= 29999000 && z >= -29999000 && z <= 29999000 && y >= 0 && y <= 255;
    }

    public static Vec3D axis(ForgeDirection direction) {
        return new Vec3D(direction.offsetX, direction.offsetY, direction.offsetZ);
    }

    public Vec3D base() {
        if (floating()) return new Vec3D(x + .5 + shiftX, y + .5 + shiftY, z + .5 + shiftZ);
        var center = new Vec3D(x + .5 + shiftX, y + .5, z + .5 + shiftZ);
        if (mounted) center = center.addScaled(axis(face), -.5);
        return horizontal() ? center : center.add(0, -.5, 0);
    }

    public boolean horizontal() {
        return face.offsetY != 0;
    }

    public DoorSite offset(int dx, int dy, int dz) {
        return new DoorSite(dimension, x + dx, y + dy, z + dz, face, up, mounted, shiftX, shiftZ, shiftY, rotation);
    }

    public DoorSite shifted(double dx, double dz) {
        if (mounted && face.offsetX != 0) dx = 0;
        if (mounted && face.offsetZ != 0) dz = 0;
        return new DoorSite(dimension, x, y, z, face, up, mounted, dx, dz, shiftY, rotation);
    }

    public Frame3D frame(DoorSettings settings, boolean centered) {
        if (floating()) return Frame3D.fromOrientation(base(), rotation);
        var vertical = axis(up);
        var center = horizontal() ? base() : base().add(0, settings.height() * (centered ? .50 : .42), 0);
        return new Frame3D(center, vertical.cross(axis(face)), vertical);
    }

    public FramelessShape shape(DoorSettings settings, boolean centered, boolean exitMounted) {
        return FramelessShape
            .doorway(settings.width(), settings.height(), settings.range(), centered, mounted, exitMounted);
    }

    public static boolean centered(DoorSite a, DoorSite b) {
        return a.horizontal() || a.floating() || b != null && (b.horizontal() || b.floating());
    }

    public void write(ByteBuf out) {
        out.writeInt(dimension)
            .writeInt(x)
            .writeInt(y)
            .writeInt(z)
            .writeByte(face.ordinal())
            .writeByte(up.ordinal())
            .writeByte(
                (mounted ? MOUNTED : 0) | (shiftX != 0 ? SHIFT_X : 0)
                    | (shiftZ != 0 ? SHIFT_Z : 0)
                    | (floating() ? FLOATING : 0));
        if (shiftX != 0) out.writeDouble(shiftX);
        if (shiftZ != 0) out.writeDouble(shiftZ);
        if (floating()) out.writeDouble(shiftY)
            .writeDouble(rotation.w())
            .writeDouble(rotation.x())
            .writeDouble(rotation.y())
            .writeDouble(rotation.z());
    }

    public static DoorSite read(ByteBuf in) {
        int dimension = in.readInt(), x = in.readInt(), y = in.readInt(), z = in.readInt();
        var face = ForgeDirection.getOrientation(in.readUnsignedByte());
        var up = ForgeDirection.getOrientation(in.readUnsignedByte());
        int flags = in.readUnsignedByte();
        if ((flags & ~(MOUNTED | SHIFT_X | SHIFT_Z | FLOATING)) != 0)
            throw new IllegalArgumentException("Invalid door flags");
        boolean floating = (flags & FLOATING) != 0;
        var site = new DoorSite(
            dimension,
            x,
            y,
            z,
            face,
            up,
            (flags & MOUNTED) != 0,
            (flags & SHIFT_X) != 0 ? in.readDouble() : 0,
            (flags & SHIFT_Z) != 0 ? in.readDouble() : 0,
            floating ? in.readDouble() : 0,
            floating ? new Quat(in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble()) : null);
        if (!site.valid()) throw new IllegalArgumentException("Invalid door coordinates");
        return site;
    }

    public NBTTagCompound tag() {
        var data = new NBTTagCompound();
        data.setInteger("Dim", dimension);
        data.setInteger("X", x);
        data.setInteger("Y", y);
        data.setInteger("Z", z);
        data.setByte("Face", (byte) face.ordinal());
        data.setByte("Up", (byte) up.ordinal());
        data.setBoolean("Mounted", mounted);
        if (shiftX != 0) data.setDouble("ShiftX", shiftX);
        if (shiftZ != 0) data.setDouble("ShiftZ", shiftZ);
        if (floating()) {
            data.setDouble("ShiftY", shiftY);
            data.setDouble("QW", rotation.w());
            data.setDouble("QX", rotation.x());
            data.setDouble("QY", rotation.y());
            data.setDouble("QZ", rotation.z());
        }
        return data;
    }

    public static DoorSite read(NBTTagCompound tag) {
        if (!tag.hasKey("Face") || !tag.hasKey("Up")) return null;
        try {
            var site = new DoorSite(
                tag.getInteger("Dim"),
                tag.getInteger("X"),
                tag.getInteger("Y"),
                tag.getInteger("Z"),
                ForgeDirection.getOrientation(tag.getByte("Face")),
                ForgeDirection.getOrientation(tag.getByte("Up")),
                tag.getBoolean("Mounted"),
                tag.getDouble("ShiftX"),
                tag.getDouble("ShiftZ"),
                tag.getDouble("ShiftY"),
                tag.hasKey("QW")
                    ? new Quat(tag.getDouble("QW"), tag.getDouble("QX"), tag.getDouble("QY"), tag.getDouble("QZ"))
                    : null);
            return site.valid() ? site : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
