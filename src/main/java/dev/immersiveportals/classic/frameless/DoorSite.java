package dev.immersiveportals.classic.frameless;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import io.netty.buffer.ByteBuf;

public record DoorSite(int dimension, int x, int y, int z, ForgeDirection face, ForgeDirection up, boolean mounted) {

    public DoorSite {
        if (face == ForgeDirection.UNKNOWN || up == ForgeDirection.UNKNOWN
            || axis(face).dot(axis(up)) != 0
            || face.offsetY == 0 && up != ForgeDirection.UP
            || face.offsetY != 0 && !mounted) throw new IllegalArgumentException("Invalid door axes");
    }

    public boolean valid() {
        return x >= -29999000 && x <= 29999000 && z >= -29999000 && z <= 29999000 && y >= 0 && y <= 255;
    }

    public static Vec3D axis(ForgeDirection direction) {
        return new Vec3D(direction.offsetX, direction.offsetY, direction.offsetZ);
    }

    public Vec3D base() {
        var center = new Vec3D(x + .5, y + .5, z + .5);
        if (mounted) center = center.addScaled(axis(face), -.5);
        return horizontal() ? center : center.add(0, -.5, 0);
    }

    public boolean horizontal() {
        return face.offsetY != 0;
    }

    public DoorSite offset(int dx, int dy, int dz) {
        return new DoorSite(dimension, x + dx, y + dy, z + dz, face, up, mounted);
    }

    public Frame3D frame(DoorSettings settings, boolean centered) {
        var vertical = axis(up);
        var center = horizontal() ? base() : base().add(0, settings.height() * (centered ? .50 : .42), 0);
        return new Frame3D(center, vertical.cross(axis(face)), vertical);
    }

    public FramelessShape shape(DoorSettings settings, boolean centered, boolean exitMounted) {
        return FramelessShape
            .doorway(settings.width(), settings.height(), settings.range(), centered, mounted, exitMounted);
    }

    public static boolean centered(DoorSite a, DoorSite b) {
        return a.horizontal() || b != null && b.horizontal();
    }

    public void write(ByteBuf out) {
        out.writeInt(dimension)
            .writeInt(x)
            .writeInt(y)
            .writeInt(z)
            .writeByte(face.ordinal())
            .writeByte(up.ordinal())
            .writeBoolean(mounted);
    }

    public static DoorSite read(ByteBuf in) {
        var site = new DoorSite(
            in.readInt(),
            in.readInt(),
            in.readInt(),
            in.readInt(),
            ForgeDirection.getOrientation(in.readUnsignedByte()),
            ForgeDirection.getOrientation(in.readUnsignedByte()),
            in.readBoolean());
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
                tag.getBoolean("Mounted"));
            return site.valid() ? site : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
