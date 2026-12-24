package dev.immersiveportals.classic.frameless;

import net.minecraft.nbt.NBTTagCompound;

import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.editor.WandGeometry;
import io.netty.buffer.ByteBuf;

public record DoorPlacement(boolean enabled, double distance, double yaw, double pitch, double roll) {

    public static final int MAX_DISTANCE = 64;
    public static final DoorPlacement SURFACE = new DoorPlacement(false, 6, 0, 0, 0);

    public DoorPlacement {
        if (!(distance >= 1 && distance <= MAX_DISTANCE
            && Math.abs(yaw) <= 180
            && Math.abs(pitch) <= 180
            && Math.abs(roll) <= 180)) throw new IllegalArgumentException("Invalid placement distance or angle");
    }

    public DoorSite site(int dimension, Vec3D center, Vec3D look, float playerYaw, int grid) {
        double heading = Math.hypot(look.x(), look.z()) < 1e-5 ? playerYaw
            : Math.toDegrees(Math.atan2(-look.x(), look.z()));
        double elevation = Math.toDegrees(Math.atan2(-look.y(), Math.hypot(look.x(), look.z())));
        var rotation = Quat.axisAngleDegrees(Vec3D.UNIT_Y, -heading - yaw)
            .mul(Quat.axisAngleDegrees(Vec3D.UNIT_X, elevation + pitch))
            .mul(Quat.axisAngleDegrees(Vec3D.UNIT_Y, 180))
            .mul(Quat.axisAngleDegrees(Vec3D.UNIT_Z, roll));
        var point = grid == 2
            ? new Vec3D(Math.floor(center.x()) + .5, Math.floor(center.y()) + .5, Math.floor(center.z()) + .5)
            : WandGeometry.snap(center, grid);
        return DoorSite.floating(dimension, Frame3D.fromOrientation(point, rotation));
    }

    protected void write(NBTTagCompound tag) {
        tag.setBoolean("Floating", enabled);
        tag.setDouble("Distance", distance);
        tag.setDouble("Yaw", yaw);
        tag.setDouble("Pitch", pitch);
        tag.setDouble("Roll", roll);
    }

    protected static DoorPlacement read(NBTTagCompound tag) {
        if (tag == null || !tag.hasKey("Distance")) return SURFACE;
        try {
            return new DoorPlacement(
                tag.getBoolean("Floating"),
                tag.getDouble("Distance"),
                tag.getDouble("Yaw"),
                tag.getDouble("Pitch"),
                tag.getDouble("Roll"));
        } catch (IllegalArgumentException invalid) {
            return SURFACE;
        }
    }

    protected void write(ByteBuf out) {
        out.writeBoolean(enabled)
            .writeDouble(distance)
            .writeDouble(yaw)
            .writeDouble(pitch)
            .writeDouble(roll);
    }

    protected static DoorPlacement read(ByteBuf in) {
        return new DoorPlacement(in.readBoolean(), in.readDouble(), in.readDouble(), in.readDouble(), in.readDouble());
    }
}
