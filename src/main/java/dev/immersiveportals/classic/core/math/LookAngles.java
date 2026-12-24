// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.math;

public class LookAngles {

    private LookAngles() {}

    public static Vec3D direction(double yawDeg, double pitchDeg) {
        double yaw = Math.toRadians(yawDeg);
        double pitch = Math.toRadians(pitchDeg);
        double cp = Math.cos(pitch);
        return new Vec3D(-Math.sin(yaw) * cp, -Math.sin(pitch), Math.cos(yaw) * cp);
    }

    public static double yawOf(Vec3D dir, double fallbackYaw) {
        if (Math.abs(dir.x()) < 1.0e-9 && Math.abs(dir.z()) < 1.0e-9) {
            return fallbackYaw;
        }
        return wrapDegrees(Math.toDegrees(Math.atan2(-dir.x(), dir.z())));
    }

    public static double pitchOf(Vec3D dir) {
        Vec3D d = dir.normalized();
        return Math.toDegrees(-Math.asin(Math.max(-1.0, Math.min(1.0, d.y()))));
    }

    public static double[] throughWarp(Warp warp, double yawDeg, double pitchDeg) {
        Vec3D d = warp.applyDirection(direction(yawDeg, pitchDeg));
        return new double[] { yawOf(d, yawDeg), pitchOf(d) };
    }

    public static double wrapDegrees(double deg) {
        double d = deg % 360.0;
        if (d >= 180.0) {
            d -= 360.0;
        }
        if (d < -180.0) {
            d += 360.0;
        }
        return d;
    }
}
