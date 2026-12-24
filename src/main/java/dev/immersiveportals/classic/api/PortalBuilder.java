package dev.immersiveportals.classic.api;

import java.util.Objects;
import java.util.UUID;

import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.core.geom.RectShape;
import dev.immersiveportals.classic.core.geom.Shape2D;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSpec;

public class PortalBuilder {

    private final WorldServer world;
    private UUID id = UUID.randomUUID();
    private UUID owner;
    private Vec3D entry;
    private Vec3D exit;
    private int destination;
    private Quat orientation = Quat.IDENTITY;
    private Quat rotation = Quat.IDENTITY;
    private Shape2D shape = RectShape.centered(1, 2);
    private double scale = 1;
    private int flags = PortalFlags.DEFAULTS;
    private boolean twoWay;
    private boolean twoSided;

    public PortalBuilder(WorldServer world) {
        this.world = Objects.requireNonNull(world);
    }

    public PortalBuilder origin(Vec3D center) {
        entry = Objects.requireNonNull(center);
        return this;
    }

    public PortalBuilder destination(int dimension, Vec3D center) {
        destination = dimension;
        exit = Objects.requireNonNull(center);
        return this;
    }

    public PortalBuilder facing(ForgeDirection facing) {
        if (facing == ForgeDirection.UNKNOWN) throw new IllegalArgumentException("Unknown face");
        var normal = new Vec3D(facing.offsetX, facing.offsetY, facing.offsetZ);
        var up = switch (facing) {
            case UP -> Vec3D.UNIT_Z.negate();
            case DOWN -> Vec3D.UNIT_Z;
            default -> Vec3D.UNIT_Y;
        };
        return orientation(Quat.fromBasis(up.cross(normal), up));
    }

    public PortalBuilder orientation(Quat value) {
        orientation = Objects.requireNonNull(value);
        return this;
    }

    public PortalBuilder size(double width, double height) {
        return shape(RectShape.centered(width, height));
    }

    public PortalBuilder shape(Shape2D value) {
        shape = Objects.requireNonNull(value);
        return this;
    }

    public PortalBuilder rotation(Quat value) {
        rotation = Objects.requireNonNull(value);
        return this;
    }

    public PortalBuilder scale(double value) {
        scale = value;
        return this;
    }

    public PortalBuilder flags(int value) {
        flags = value;
        return this;
    }

    public PortalBuilder owner(UUID player) {
        owner = player;
        return this;
    }

    public PortalBuilder twoWay() {
        twoWay = true;
        return this;
    }

    public PortalBuilder twoSided() {
        twoSided = true;
        return this;
    }

    public PortalBuilder groupId(UUID value) {
        id = Objects.requireNonNull(value);
        return this;
    }

    public PortalGroup preview() {
        if (entry == null || exit == null) throw new IllegalStateException("Origin and destination are required");
        var spec = new PortalSpec(
            id,
            GroupRole.PRIMARY,
            entry,
            orientation,
            shape,
            Integer.toString(destination),
            exit,
            rotation,
            scale,
            flags,
            owner);
        return new PortalGroup(world.provider.dimensionId, spec, twoWay, twoSided);
    }

    public UUID build() {
        PortalRegistry.get(world)
            .create(preview());
        return id;
    }
}
