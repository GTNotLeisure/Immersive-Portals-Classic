package dev.immersiveportals.classic.frameless;

import java.util.UUID;

import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalEdge;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSpec;

public record DoorEndpoint(UUID id, UUID owner, DoorSite site, DoorSite other, DoorSettings settings, boolean reverse,
    boolean personal) {

    public DoorEndpoint(UUID id, UUID owner, DoorSite site, DoorSite other, DoorSettings settings, boolean reverse) {
        this(id, owner, site, other, settings, reverse, false);
    }

    public boolean visibleTo(UUID player) {
        return !personal || owner.equals(player);
    }

    public boolean centered() {
        return DoorSite.centered(site, other);
    }

    public boolean launcher() {
        return settings.range() == FramelessShape.LONG_RANGE;
    }

    public DoorEndpoint opposite() {
        if (other == null) throw new IllegalStateException("Unpaired portal");
        return new DoorEndpoint(id, owner, other, site, settings, !reverse, personal);
    }

    public PortalGroup group(PortalGroup previous) {
        if (other == null) throw new IllegalStateException("Unpaired portal");
        if (reverse) return opposite().group(previous);
        boolean centered = centered();
        var a = site.frame(settings, centered);
        var b = other.frame(settings, centered);
        var shape = site.shape(settings, centered, other.mounted());
        var rotation = b.reversed()
            .orientation()
            .mul(
                a.orientation()
                    .inverse());
        // Re-linking preserves the user's access, border and sidedness options.
        int flags = previous == null
            ? (settings.border() ? PortalEdge.EMBER : PortalEdge.OFF).apply(PortalFlags.DEFAULTS)
            : previous.primary()
                .flags();
        if (personal) flags |= PortalFlags.PLAYER_SPECIFIC;
        flags = PortalFlags.with(flags, PortalFlags.FLOATING_ENTRY, site.floating());
        flags = PortalFlags.with(flags, PortalFlags.FLOATING_EXIT, other.floating());
        var spec = new PortalSpec(
            id,
            GroupRole.PRIMARY,
            a.origin(),
            a.orientation(),
            shape,
            Integer.toString(other.dimension()),
            b.origin(),
            rotation,
            1,
            flags,
            owner);
        return new PortalGroup(
            site.dimension(),
            spec,
            previous == null || previous.twoWay(),
            previous == null ? !site.mounted() && !other.mounted() : previous.twoSided());
    }

    public static DoorEndpoint from(PortalGroup group, boolean reverse) {
        if (group == null || group.attached()) return null;
        var spec = group.primary();
        if (!(spec.shape() instanceof FramelessShape door) || spec.scale() != 1
            || spec.owner() == null
            || spec.hasFlag(PortalFlags.FRAME_BOUND)
            || spec.hasFlag(PortalFlags.MIRROR)) return null;
        int w = (int) Math.round(
            door.bounds()
                .width() - 3);
        int h = (int) Math.round(
            door.centered() ? door.bounds()
                .height() - 3
                : door.bounds()
                    .height() / 1.24);
        var settings = new DoorSettings(w, h, door.range(), true, PortalEdge.of(spec.flags()) == PortalEdge.EMBER);
        if (!FramelessShape
            .doorway(
                settings.width(),
                settings.height(),
                door.range(),
                door.centered(),
                door.mounted(),
                door.exitMounted())
            .equals(door)) return null;
        var exitFrame = Frame3D.fromOrientation(
            spec.exitOrigin(),
            spec.rotation()
                .mul(spec.orientation()))
            .reversed();
        var a = recover(group.dimension(), spec.frame(), door, settings, spec.hasFlag(PortalFlags.FLOATING_ENTRY));
        var b = recover(
            Integer.parseInt(spec.targetDimension()),
            exitFrame,
            door.forExit(1),
            settings,
            spec.hasFlag(PortalFlags.FLOATING_EXIT));
        if (a == null || b == null || DoorSite.centered(a, b) != door.centered()) return null;
        var first = new DoorEndpoint(
            group.id(),
            spec.owner(),
            a,
            b,
            settings,
            false,
            spec.hasFlag(PortalFlags.PLAYER_SPECIFIC));
        return reverse ? first.opposite() : first;
    }

    private static ForgeDirection direction(Vec3D vector) {
        for (var face : ForgeDirection.VALID_DIRECTIONS) if (DoorSite.axis(face)
            .approxEquals(vector, 1e-6)) return face;
        return ForgeDirection.UNKNOWN;
    }

    private static DoorSite recover(int dimension, Frame3D frame, FramelessShape shape, DoorSettings settings,
        boolean floating) {
        if (floating) {
            if (shape.mounted()) return null;
            var site = DoorSite.floating(dimension, frame);
            return site.valid() ? site : null;
        }
        var face = direction(frame.normal());
        var up = direction(frame.axisV());
        if (face == ForgeDirection.UNKNOWN || up == ForgeDirection.UNKNOWN
            || face.offsetY == 0 && up != ForgeDirection.UP
            || face.offsetY != 0 && !shape.mounted()) return null;
        var base = frame.origin();
        if (face.offsetY == 0) base = base.add(0, .5 - settings.height() * (shape.centered() ? .50 : .42), 0);
        if (shape.mounted()) base = base.addScaled(DoorSite.axis(face), .5);
        int x = (int) Math.floor(base.x()), y = (int) Math.floor(base.y()), z = (int) Math.floor(base.z());
        var site = new DoorSite(dimension, x, y, z, face, up, shape.mounted())
            .shifted(base.x() - (x + .5), base.z() - (z + .5));
        return site.valid() && site.frame(settings, shape.centered())
            .approxEquals(frame, 1e-6) ? site : null;
    }
}
