// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.anim;

import dev.immersiveportals.classic.core.geom.Shape2D;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public record PoseDelta(Vec3D entryOffset, Quat entryRotation, Vec3D exitOffset, Quat exitRotation, double scaleFactor,
    double sizeU, double sizeV) {

    public static final PoseDelta NONE = new PoseDelta(Vec3D.ZERO, Quat.IDENTITY, Vec3D.ZERO, Quat.IDENTITY, 1, 1, 1);

    public static PoseDelta entryMove(Vec3D offset) {
        return new PoseDelta(offset, Quat.IDENTITY, Vec3D.ZERO, Quat.IDENTITY, 1, 1, 1);
    }

    public static PoseDelta entrySpin(Quat rotation) {
        return new PoseDelta(Vec3D.ZERO, rotation, Vec3D.ZERO, Quat.IDENTITY, 1, 1, 1);
    }

    public static PoseDelta exitSpin(Quat rotation) {
        return new PoseDelta(Vec3D.ZERO, Quat.IDENTITY, Vec3D.ZERO, rotation, 1, 1, 1);
    }

    public static PoseDelta resize(double u, double v) {
        return new PoseDelta(Vec3D.ZERO, Quat.IDENTITY, Vec3D.ZERO, Quat.IDENTITY, 1, u, v);
    }

    public boolean isNone() {
        return this.equals(NONE) || (entryOffset.lengthSquared() == 0 && entryRotation.isIdentity()
            && exitOffset.lengthSquared() == 0
            && exitRotation.isIdentity()
            && scaleFactor == 1
            && sizeU == 1
            && sizeV == 1);
    }

    public static PoseDelta interpolate(PoseDelta a, PoseDelta b, double t) {
        return new PoseDelta(
            a.entryOffset.lerp(b.entryOffset, t),
            Quat.slerp(a.entryRotation, b.entryRotation, t),
            a.exitOffset.lerp(b.exitOffset, t),
            Quat.slerp(a.exitRotation, b.exitRotation, t),
            a.scaleFactor + (b.scaleFactor - a.scaleFactor) * t,
            a.sizeU + (b.sizeU - a.sizeU) * t,
            a.sizeV + (b.sizeV - a.sizeV) * t);
    }

    public PoseDelta then(PoseDelta next) {
        return new PoseDelta(
            entryOffset.add(next.entryOffset),
            next.entryRotation.mul(entryRotation)
                .normalized(),
            exitOffset.add(next.exitOffset),
            next.exitRotation.mul(exitRotation)
                .normalized(),
            scaleFactor * next.scaleFactor,
            sizeU * next.sizeU,
            sizeV * next.sizeV);
    }

    public PortalSnapshot applyTo(PortalSnapshot base) {
        if (isNone()) {
            return base;
        }
        PortalSnapshot s = base;
        if (sizeU != 1 || sizeV != 1) {
            Shape2D shape = base.shape()
                .scaled(sizeU, sizeV);
            s = s.withShape(shape);
        }
        if (entryOffset.lengthSquared() != 0 || !entryRotation.isIdentity()) {
            Frame3D moved = base.frame()
                .rotated(entryRotation)
                .translated(entryOffset);
            s = s.withFrame(moved);
        }
        if (exitOffset.lengthSquared() != 0 || !exitRotation.isIdentity() || scaleFactor != 1) {
            Vec3D exitOrigin = s.warp()
                .applyPoint(
                    s.frame()
                        .origin());
            Warp post = Warp.rotationAbout(exitOrigin, exitRotation)
                .then(Warp.scalingAbout(exitOrigin, scaleFactor))
                .then(Warp.translation(exitOffset));
            s = s.withWarp(
                s.warp()
                    .then(post));
        }
        return s;
    }
}
