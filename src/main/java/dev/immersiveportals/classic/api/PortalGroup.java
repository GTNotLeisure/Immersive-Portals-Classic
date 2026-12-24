package dev.immersiveportals.classic.api;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import dev.immersiveportals.classic.core.geom.AnnulusShape;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.geom.PenShape;
import dev.immersiveportals.classic.core.geom.PolygonShape;
import dev.immersiveportals.classic.core.geom.RectShape;
import dev.immersiveportals.classic.core.geom.RectUnionShape;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalGroupLayout;
import dev.immersiveportals.classic.core.portal.PortalSpec;
import dev.immersiveportals.classic.core.portal.PortalSpecCodec;

public record PortalGroup(int dimension, PortalSpec primary, boolean twoWay, boolean twoSided,
    PortalAttachment attachment) {

    public static final double MAX_SIZE = 64;
    public static final double MAX_SCALE = 16;

    public PortalGroup(int dimension, PortalSpec primary, boolean twoWay, boolean twoSided) {
        this(dimension, primary, twoWay, twoSided, null);
    }

    public boolean attached() {
        return attachment != null;
    }

    public PortalGroup {
        Objects.requireNonNull(primary, "primary");
        if (primary.role() != GroupRole.PRIMARY) {
            throw new IllegalArgumentException("Expected a primary surface");
        }
        if (!Integer.toString(Integer.parseInt(primary.targetDimension()))
            .equals(primary.targetDimension())) {
            throw new IllegalArgumentException("Use a decimal dimension ID");
        }
        if (primary.hasFlag(PortalFlags.PLAYER_SPECIFIC) && primary.owner() == null) {
            throw new IllegalArgumentException("A private portal needs an owner");
        }
        if (primary.hasFlag(PortalFlags.MIRROR) && (twoWay || primary.hasFlag(PortalFlags.TELEPORTABLE))) {
            throw new IllegalArgumentException("A mirror cannot be a two-way or traversable portal");
        }
        if (primary.scale() < 1 / MAX_SCALE || primary.scale() > MAX_SCALE) {
            throw new IllegalArgumentException("Scale must be between 1/16 and 16");
        }
        var shape = primary.shape();
        if (!(shape instanceof RectShape || shape instanceof RectUnionShape
            || shape instanceof PenShape
            || shape instanceof PolygonShape
            || shape instanceof AnnulusShape
            || shape instanceof CylinderShape
            || shape instanceof FramelessShape)) {
            throw new IllegalArgumentException("Unregistered shape codec");
        }
        var bounds = shape.bounds();
        double limit = MAX_SIZE / Math.max(1, primary.scale());
        if (!(bounds.width() > 0 && bounds.width() <= limit
            && bounds.height() > 0
            && bounds.height() <= limit
            && Math.abs(bounds.centerU()) <= MAX_SIZE
            && Math.abs(bounds.centerV()) <= MAX_SIZE
            && shape.area() > 0
            && Double.isFinite(shape.area()))) {
            throw new IllegalArgumentException("Invalid entry or exit size");
        }
        if (shape instanceof RectUnionShape union && union.parts()
            .size() > PortalSpecCodec.MAX_SHAPE_ELEMENTS
            || shape instanceof PolygonShape polygon && polygon.vertexCount() > PortalSpecCodec.MAX_SHAPE_ELEMENTS) {
            throw new IllegalArgumentException("Too many shape elements");
        }
        validatePosition(primary.origin());
        validatePosition(primary.exitOrigin());
    }

    private static void validatePosition(Vec3D point) {
        if (Math.abs(point.x()) > 29999000 || Math.abs(point.z()) > 29999000 || point.y() < 0 || point.y() > 256) {
            throw new IllegalArgumentException("Portal center outside the world");
        }
    }

    public UUID id() {
        return primary.group();
    }

    public boolean visibleTo(UUID player) {
        return !primary.hasFlag(PortalFlags.PLAYER_SPECIFIC) || primary.owner()
            .equals(player);
    }

    public List<PortalFace> faces() {
        var snapshot = primary.toSnapshot(id(), Integer.toString(dimension));
        var sides = PortalGroupLayout.layout(snapshot, twoWay, twoSided);
        var faces = new ArrayList<PortalFace>(sides.size());
        sides.forEach((role, surface) -> faces.add(new PortalFace(this, role, surface)));
        return List.copyOf(faces);
    }
}
