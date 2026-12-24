// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.portal;

import java.util.Objects;
import java.util.UUID;

import dev.immersiveportals.classic.core.geom.Shape2D;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;

public record PortalSpec(UUID group, GroupRole role, Vec3D origin, Quat orientation, Shape2D shape,
    String targetDimension, Vec3D exitOrigin, Quat rotation, double scale, int flags, UUID owner) {

    public PortalSpec {
        Objects.requireNonNull(group, "group");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(origin, "origin");
        orientation = Objects.requireNonNull(orientation, "orientation")
            .normalized();
        Objects.requireNonNull(shape, "shape");
        Objects.requireNonNull(targetDimension, "targetDimension");
        Objects.requireNonNull(exitOrigin, "exitOrigin");
        rotation = Objects.requireNonNull(rotation, "rotation")
            .normalized();
        if (!Double.isFinite(orientation.normSquared()) || !Double.isFinite(rotation.normSquared())) {
            throw new IllegalArgumentException("non-finite rotation");
        }
        if (!(scale > 0) || !Double.isFinite(scale)) {
            throw new IllegalArgumentException("scale must be finite and > 0: " + scale);
        }
        if (!origin.isFinite() || !exitOrigin.isFinite()) {
            throw new IllegalArgumentException("non-finite position");
        }
    }

    public Frame3D frame() {
        return Frame3D.fromOrientation(origin, orientation);
    }

    public PortalSnapshot toSnapshot(UUID id, String dimension) {
        return PortalSnapshot
            .create(id, dimension, frame(), shape, targetDimension, exitOrigin, rotation, scale, flags);
    }

    public static PortalSpec fromSnapshot(PortalSnapshot s, UUID group, GroupRole role, UUID owner) {
        Warp w = s.warp();
        Quat rot = w.rotationPart(
            s.frame()
                .normal());
        return new PortalSpec(
            group,
            role,
            s.frame()
                .origin(),
            s.frame()
                .orientation(),
            s.shape(),
            s.targetDimension(),
            s.exitOrigin(),
            rot,
            w.scale(),
            s.flags(),
            owner);
    }

    public PortalSpec withOrigin(Vec3D newOrigin) {
        return new PortalSpec(
            group,
            role,
            newOrigin,
            orientation,
            shape,
            targetDimension,
            exitOrigin,
            rotation,
            scale,
            flags,
            owner);
    }

    public PortalSpec withFlags(int newFlags) {
        return new PortalSpec(
            group,
            role,
            origin,
            orientation,
            shape,
            targetDimension,
            exitOrigin,
            rotation,
            scale,
            newFlags,
            owner);
    }

    public boolean hasFlag(int flag) {
        return PortalFlags.has(flags, flag);
    }
}
