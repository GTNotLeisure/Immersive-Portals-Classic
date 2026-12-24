package dev.immersiveportals.classic.editor;

import java.util.List;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.MathHelper;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.portal.LoadedRay;

public record PortalAnchor(int dimension, Vec3D center, ForgeDirection facing, int rotX, int rotY, int rotZ) {

    public static final int RANGE = 16;

    public PortalAnchor {
        rotX = Math.floorMod(rotX, 360);
        rotY = Math.floorMod(rotY, 360);
        rotZ = Math.floorMod(rotZ, 360);
    }

    public record Transform(int rotX, int rotY, int rotZ, Vec3D offset) {

        public static final Transform NONE = new Transform(0, 0, 0, Vec3D.ZERO);
        public static final double MAX_OFFSET = 8;

        public Transform {
            rotX = Math.floorMod(rotX, 360);
            rotY = Math.floorMod(rotY, 360);
            rotZ = Math.floorMod(rotZ, 360);
            if (!offset.isFinite() || offset.maxAbsComponent() > MAX_OFFSET)
                throw new IllegalArgumentException("Invalid placement offset");
        }

        public PortalAnchor apply(PortalAnchor base) {
            if (equals(NONE)) return base;
            return new PortalAnchor(
                base.dimension,
                base.center.add(offset),
                base.facing,
                base.rotX + rotX,
                base.rotY + rotY,
                base.rotZ + rotZ);
        }
    }

    public static Vec3D eye(EntityPlayer player) {
        double offset = player.getEyeHeight() - (player.worldObj.isRemote ? player.getDefaultEyeHeight() : 0);
        return new Vec3D(player.posX, player.posY + offset, player.posZ);
    }

    public static ForgeDirection forward(EntityPlayer player) {
        return switch (MathHelper.floor_double(player.rotationYaw / 90.0 + 0.5) & 3) {
            case 0 -> ForgeDirection.SOUTH;
            case 1 -> ForgeDirection.WEST;
            case 2 -> ForgeDirection.NORTH;
            default -> ForgeDirection.EAST;
        };
    }

    public static int flatYaw(ForgeDirection look) {
        return switch (look) {
            case SOUTH -> 180;
            case WEST -> 90;
            case EAST -> 270;
            default -> 0;
        };
    }

    public static PortalAnchor inFront(EntityPlayer player, double height, int distance, boolean flat) {
        return inFront(player, height, distance, flat, 0, 2);
    }

    public static PortalAnchor inFront(EntityPlayer player, double height, int distance, boolean flat, int rotX,
        int rotY, int rotZ, int grid) {
        ForgeDirection look = forward(player);
        boolean horizontal = flat || Math.abs(player.rotationPitch) >= 55F;
        double px = Math.floor(player.posX) + (grid == 1 ? 0.0 : 0.5) + look.offsetX * distance;
        double py = player.boundingBox.minY + (horizontal ? 0.5 : height * 0.5);
        double pz = Math.floor(player.posZ) + (grid == 1 ? 0.0 : 0.5) + look.offsetZ * distance;
        if (horizontal) {
            return new PortalAnchor(
                player.dimension,
                new Vec3D(px, py, pz),
                player.rotationPitch < 0 ? ForgeDirection.DOWN : ForgeDirection.UP,
                rotX,
                flatYaw(look) + rotY,
                rotZ);
        }
        return new PortalAnchor(player.dimension, new Vec3D(px, py, pz), look.getOpposite(), rotX, rotY, rotZ);
    }

    public static PortalAnchor inFront(EntityPlayer player, double height, int distance, boolean flat, int yawOffset,
        int grid) {
        return inFront(player, height, distance, flat, 0, yawOffset, 0, grid);
    }

    public static PortalAnchor onBlock(EntityPlayer player, int x, int y, int z, ForgeDirection face, double height,
        boolean flat) {
        return onBlock(player, x, y, z, face, height, flat, 0, 2);
    }

    /**
     * Computes a smartly oriented, edge-snapped portal anchor on a targeted block face.
     * Supports automatic floor/ceiling/wall detection, optional placement rotation, and grid snapping.
     */
    public static PortalAnchor onBlock(EntityPlayer player, int x, int y, int z, ForgeDirection face, double height,
        boolean flat, int yawOffset, int grid) {
        return onBlock(player, x, y, z, face, height, flat, 0, yawOffset, 0, grid);
    }

    /**
     * Computes a smartly oriented portal anchor on a targeted block face.
     * Supports Free (grid=0), Edge Snap (grid=1, default), Center Snap (grid=2),
     * automatic floor/ceiling/wall detection following player facing, and XYZ Euler rotation.
     */
    public static PortalAnchor onBlock(EntityPlayer player, int x, int y, int z, ForgeDirection face, double height,
        boolean flat, int rotX, int rotY, int rotZ, int grid) {
        boolean horizontal = flat || (face.offsetY != 0 && Math.abs(player.rotationPitch) >= 45F);
        ForgeDirection look = forward(player);
        double bx = grid == 2 ? x + 0.5 : (face.offsetX > 0 ? x + 1.0 : face.offsetX < 0 ? x : x + 0.5);
        double bz = grid == 2 ? z + 0.5 : (face.offsetZ > 0 ? z + 1.0 : face.offsetZ < 0 ? z : z + 0.5);
        if (horizontal) {
            ForgeDirection normal = face == ForgeDirection.DOWN ? ForgeDirection.DOWN : ForgeDirection.UP;
            double edgeY = grid == 2 ? y + 0.5 : (normal == ForgeDirection.UP ? y + 1.0 + 0.02 : y - 0.02);
            return new PortalAnchor(
                player.dimension,
                new Vec3D(bx, edgeY, bz),
                normal,
                rotX,
                flatYaw(look) + rotY,
                rotZ);
        }
        if (face.offsetY != 0) {
            double baseY = face == ForgeDirection.UP ? y + 1.0 : y;
            double offsetY = face == ForgeDirection.UP ? height * 0.5 : -height * 0.5;
            ForgeDirection facing = look.getOpposite();
            double edgeX = grid == 1 ? x + (look.offsetX > 0 ? 1.0 : look.offsetX < 0 ? 0.0 : 0.5) : x + 0.5;
            double edgeZ = grid == 1 ? z + (look.offsetZ > 0 ? 1.0 : look.offsetZ < 0 ? 0.0 : 0.5) : z + 0.5;
            return new PortalAnchor(
                player.dimension,
                new Vec3D(edgeX, baseY + offsetY, edgeZ),
                facing,
                rotX,
                rotY,
                rotZ);
        }
        // Keep the plane just off the wall and use the center option for the vertical reference.
        double edgeX = x + 0.5 + face.offsetX * 0.52;
        double edgeZ = z + 0.5 + face.offsetZ * 0.52;
        double baseY = (grid == 2 ? y + 0.5 : y) + height * 0.5;
        return new PortalAnchor(player.dimension, new Vec3D(edgeX, baseY, edgeZ), face, rotX, rotY, rotZ);
    }

    public PortalAnchor(int dimension, Vec3D center, ForgeDirection facing) {
        this(dimension, center, facing, 0, 0, 0);
    }

    public PortalAnchor(int dimension, Vec3D center, ForgeDirection facing, int yawOffset) {
        this(dimension, center, facing, 0, yawOffset, 0);
    }

    public Frame3D frame() {
        Vec3D normal = new Vec3D(facing.offsetX, facing.offsetY, facing.offsetZ);
        // Use the same horizontal reference axis for both UP and DOWN so floor-to-ceiling pairs
        // produce an identity orientation transform (no 180-degree view flip during infinite falls).
        Vec3D up = facing.offsetY != 0 ? Vec3D.UNIT_Z.negate() : Vec3D.UNIT_Y;
        Frame3D base = new Frame3D(center, up.cross(normal), up);
        Quat q = base.orientation();
        // Preserve Forge's upright yaw direction and the existing floor/ceiling reference.
        // Apply the full angle once, then pitch and roll in the rotated local frame.
        if (rotY != 0) q = Quat.axisAngleDegrees(Vec3D.UNIT_Y, facing.offsetY == 0 ? -rotY : rotY)
            .mul(q);
        if (rotX != 0) q = q.mul(Quat.axisAngleDegrees(Vec3D.UNIT_X, rotX));
        if (rotZ != 0) q = q.mul(Quat.axisAngleDegrees(Vec3D.UNIT_Z, rotZ));
        return Frame3D.fromOrientation(center, q);
    }

    public Quat through(PortalAnchor exit) {
        return exit.frame()
            .reversed()
            .orientation()
            .mul(
                frame().orientation()
                    .inverse());
    }

    public static boolean atExit(GroupRole role) {
        return role == GroupRole.REVERSE || role == GroupRole.REVERSE_BACKFACE;
    }

    public static boolean coincident(int dimension, Vec3D center, int otherDimension, Vec3D otherCenter) {
        return dimension == otherDimension && center.distanceSquaredTo(otherCenter) < 0.01;
    }

    public boolean overlapsCopy(PortalFace source) {
        var portal = source.portal();
        return coincident(
            dimension,
            center,
            Integer.parseInt(portal.dimension()),
            portal.frame()
                .origin())
            || coincident(dimension, center, Integer.parseInt(portal.targetDimension()), portal.exitOrigin());
    }

    public static boolean clearPath(EntityPlayer player, Vec3D point) {
        Vec3D from = eye(player);
        Vec3D to = point.addScaled(
            from.sub(point)
                .normalized(),
            0.01);
        var ray = LoadedRay.trace(player.worldObj, from, to);
        return ray.complete() && ray.hit() == null;
    }

    /**
     * Prefer the first opening under the crosshair. Only commands may fall back to the nearest opening.
     */
    public static PortalFace select(EntityPlayer player, List<PortalFace> candidates, boolean fallback) {
        return select(player, candidates, fallback, RANGE);
    }

    public static PortalFace select(EntityPlayer player, List<PortalFace> candidates, boolean fallback, double range) {
        Vec3D from = eye(player);
        var look = player.getLookVec();
        Vec3D ray = new Vec3D(look.xCoord, look.yCoord, look.zCoord);
        var to = from.addScaled(ray, range);
        PortalFace hit = null;
        PortalFace nearest = null;
        double best = range + 1.0e-6;
        double closest = best;
        for (var face : candidates) {
            if (!face.group()
                .visibleTo(player.getUniqueID())) continue;
            var portal = face.portal();
            if (fallback) {
                double d = portal.distanceTo(from);
                if (d < closest) {
                    closest = d;
                    nearest = face;
                }
            }
            double fraction = face.group()
                .twoSided() ? portal.crossingFraction(from, to, 0) : portal.surfaceFraction(from, to);
            double distance = range * fraction;
            if (!Double.isFinite(distance) || distance < 0 || distance > best) continue;
            if (distance == best && portal.normalAt(from.lerp(to, fraction))
                .dot(ray) > 0) continue;
            best = distance;
            hit = face;
        }
        if (hit != null && !fallback && !clearPath(player, from.addScaled(ray, best))) return null;
        return hit == null ? nearest : hit;
    }
}
