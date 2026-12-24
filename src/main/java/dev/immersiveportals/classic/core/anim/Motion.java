// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.anim;

import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;

@FunctionalInterface
public interface Motion {

    PoseDelta sample(double ticks);

    default Motion plus(Motion other) {
        return t -> sample(t).then(other.sample(t));
    }

    default Motion delayed(double delayTicks) {
        return t -> t < delayTicks ? PoseDelta.NONE : sample(t - delayTicks);
    }

    default Motion speed(double factor) {
        return t -> sample(t * factor);
    }

    Motion NONE = t -> PoseDelta.NONE;

    static Motion spinEntry(Vec3D axis, double degreesPerTick) {
        return t -> PoseDelta.entrySpin(Quat.axisAngleDegrees(axis, degreesPerTick * t));
    }

    static Motion spinExit(Vec3D axis, double degreesPerTick) {
        return t -> PoseDelta.exitSpin(Quat.axisAngleDegrees(axis, degreesPerTick * t));
    }

    static Motion bob(Vec3D direction, double amplitude, double periodTicks) {
        return t -> PoseDelta.entryMove(
            direction.normalized()
                .mul(amplitude * Math.sin(2 * Math.PI * t / periodTicks)));
    }

    static Motion open(double durationTicks, Easing easing) {
        return t -> {
            double k = easing.applyClamped(t / durationTicks);
            double s = Math.max(1.0e-3, k);
            return PoseDelta.resize(s, s);
        };
    }
}
