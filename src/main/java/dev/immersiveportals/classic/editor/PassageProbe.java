package dev.immersiveportals.classic.editor;

import java.util.Locale;

import net.minecraft.command.CommandException;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.api.PortalConnections;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.compat.Protection;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.BlockPassage;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public record PassageProbe(int x, int y, int z, ForgeDirection direction) {

    public static PassageProbe aimed(EntityPlayer player, PortalFace face) {
        var portal = face.portal();
        var eye = PortalAnchor.eye(player);
        var ray = WandGeometry.look(player);
        var to = eye.addScaled(ray, PortalAnchor.RANGE);
        double fraction = face.group()
            .twoSided() ? portal.crossingFraction(eye, to, 0) : portal.surfaceFraction(eye, to);
        if (!Double.isFinite(fraction)) return null;
        var hit = eye.lerp(to, fraction);
        var tangent = portal.tangentAt(hit);
        var normal = tangent.normal();
        double dot = normal.dot(ray);
        if (Math.abs(dot) < 1.0e-8) return null;
        int axis = normal.dominantAxis();
        int sign = normal.get(axis) * dot < 0 ? -1 : 1;
        var step = Vec3D.unit(axis)
            .mul(sign);
        // Re-intersect at the center of the selected column, not at the fractional crosshair position.
        var column = new Vec3D(Math.floor(hit.x()) + .5, Math.floor(hit.y()) + .5, Math.floor(hit.z()) + .5);
        var plane = project(portal, column, dot < 0 ? step : step.negate());
        if (plane == null) plane = column.addScaled(step, -tangent.signedDistance(column) / normal.dot(step));
        var from = plane.addScaled(step, -.50000001);
        var direction = switch (axis) {
            case 0 -> sign > 0 ? ForgeDirection.EAST : ForgeDirection.WEST;
            case 1 -> sign > 0 ? ForgeDirection.UP : ForgeDirection.DOWN;
            default -> sign > 0 ? ForgeDirection.SOUTH : ForgeDirection.NORTH;
        };
        return new PassageProbe(
            (int) Math.floor(from.x()),
            (int) Math.floor(from.y()),
            (int) Math.floor(from.z()),
            direction);
    }

    public Vec3D center() {
        return new Vec3D(x + .5, y + .5, z + .5);
    }

    public Vec3D step() {
        return new Vec3D(direction.offsetX, direction.offsetY, direction.offsetZ);
    }

    private static Vec3D project(PortalSnapshot portal, Vec3D point, Vec3D direction) {
        var frame = portal.frame();
        if (portal.shape() instanceof CylinderShape cylinder) {
            var a = point.addScaled(direction, -4);
            var b = point.addScaled(direction, 4);
            double t = cylinder.supportingFraction(frame.toLocal(a), frame.toLocal(b), 0);
            return Double.isFinite(t) ? a.lerp(b, t) : null;
        }
        double slope = frame.normal()
            .dot(direction);
        return Math.abs(slope) < 1e-8 ? null : point.addScaled(direction, -frame.signedDistance(point) / slope);
    }

    /**
     * Outside the cylinder silhouette there is no projected point. Never join across that gap.
     */
    public Vec3D sample(PortalSnapshot portal, double u, double v, boolean reverse) {
        var motion = step();
        int axis = motion.dominantAxis();
        var point = center().addScaled(Vec3D.unit((axis + 1) % 3), .5 * u)
            .addScaled(Vec3D.unit((axis + 2) % 3), .5 * v);
        return project(portal, point, reverse ? motion.negate() : motion);
    }

    public boolean covers(PortalFace face) {
        return BlockPassage.coverage(face.portal(), center(), step()) == BlockPassage.Coverage.FULL;
    }

    public String coordinates() {
        return x + " " + y + " " + z;
    }

    public String directionKey() {
        return "probe." + direction.name()
            .toLowerCase(Locale.ROOT);
    }

    public static void inspect(EntityPlayer player, PortalFace face) {
        var probe = aimed(player, face);
        if (probe == null) throw new CommandException("ipclassic.stick.aim", PortalAnchor.RANGE);
        probe.report(player);
    }

    public void report(EntityPlayer player) {
        if (!(player.worldObj instanceof WorldServer world)) return;
        var registry = PortalRegistry.get(world);
        PortalEdit.requirePermission(registry, player, null);
        var result = PortalConnections.inspect(world, x, y, z, direction);
        PortalReport
            .line(player, "probe.from", coordinates(), new ChatComponentTranslation("ipclassic." + directionKey()));
        if (result instanceof PortalConnections.Rejection rejected) {
            PortalReport.line(
                player,
                "probe." + rejected.name()
                    .toLowerCase(Locale.ROOT));
            return;
        }
        var link = (PortalConnections.Link) result;
        PortalEdit.requirePermission(
            registry,
            player,
            link.face()
                .group());
        var target = link.world();
        if (!Protection.allowLink(world, x, z, target, link.x(), link.z())) {
            PortalReport.line(player, "probe.claim");
            return;
        }
        var exit = new PassageProbe(link.x(), link.y(), link.z(), link.direction());
        PortalReport.line(
            player,
            "probe.to",
            target.provider.dimensionId,
            exit.coordinates(),
            new ChatComponentTranslation("ipclassic." + exit.directionKey()));
        if (!target.isAirBlock(exit.x, exit.y, exit.z)) {
            PortalReport.line(player, "probe.occupied");
        } else if (!world.isAirBlock(x, y, z) && link.rotation()
            .metadata(world.getBlock(x, y, z), world.getBlockMetadata(x, y, z)) < 0) {
                PortalReport.line(player, "probe.pose");
            } else {
                PortalReport.line(player, "probe.fit");
            }
    }
}
