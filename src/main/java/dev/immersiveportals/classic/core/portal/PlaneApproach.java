package dev.immersiveportals.classic.core.portal;

import dev.immersiveportals.classic.core.math.Plane3D;
import dev.immersiveportals.classic.core.math.Vec3D;

public class PlaneApproach {

    private static final double EPSILON = 1e-9;
    private static final double MAX_STEP_SQUARED = 16;
    private int dimension;
    private boolean sampled;
    private double x, y, z;
    private double previousX, previousY, previousZ;
    private Plane3D contact;

    /*
     * Keep the last distinct position while the player stands still and turns on the opening.
     */
    public void sample(int dimension, double x, double y, double z) {
        if (sampled && this.dimension == dimension && x == this.x && y == this.y && z == this.z) return;
        double dx = this.x - x, dy = this.y - y, dz = this.z - z;
        boolean nearby = sampled && this.dimension == dimension && dx * dx + dy * dy + dz * dz <= MAX_STEP_SQUARED;
        if (!nearby || contact != null && Math.abs(contact.signedDistance(new Vec3D(x, y, z))) > EPSILON)
            contact = null;
        previousX = nearby ? this.x : x;
        previousY = nearby ? this.y : y;
        previousZ = nearby ? this.z : z;
        sampled = true;
        this.dimension = dimension;
        this.x = x;
        this.y = y;
        this.z = z;
    }

    private double distance(PortalSnapshot portal, Vec3D origin, int dimension) {
        if (!sampled || this.dimension != dimension) return 0;
        var recent = new Vec3D(x, y, z);
        if (recent.distanceSquaredTo(origin) > MAX_STEP_SQUARED) return 0;
        var plane = portal.plane();
        /*
         * Walking along the same surface can leave both samples on it. Keep only the incoming orientation.
         */
        if (contact != null && Math.abs(contact.signedDistance(origin)) <= EPSILON) {
            double alignment = contact.normal()
                .dot(plane.normal());
            if (Math.abs(alignment) >= 1 - EPSILON) return alignment;
        }
        double side = portal.signedDistance(recent);
        if (Math.abs(side) <= EPSILON) {
            var previous = new Vec3D(previousX, previousY, previousZ);
            if (previous.distanceSquaredTo(origin) > MAX_STEP_SQUARED) return 0;
            side = portal.signedDistance(previous);
        }
        if (Math.abs(side) > EPSILON) contact = side > 0 ? plane : plane.flipped();
        return side;
    }

    /*
     * An initial spawn on a surface has no incoming side. Only the original orientation owns that tie.
     */
    public static boolean facing(PortalSnapshot portal, GroupRole role, Vec3D origin, int dimension,
        PlaneApproach history) {
        if (portal.curved()) return true;
        double side = portal.signedDistance(origin);
        if (Math.abs(side) > EPSILON) return side > 0;
        if (!portal.projectsInside(origin)) return false;
        double before = history == null ? 0 : history.distance(portal, origin, dimension);
        if (Math.abs(before) > EPSILON) return before > 0;
        return role == GroupRole.PRIMARY || role == GroupRole.REVERSE;
    }

    public static double first(PortalSnapshot portal, GroupRole role, Vec3D origin, Vec3D end, int dimension,
        PlaneApproach history) {
        if (portal.curved() || Math.abs(portal.signedDistance(origin)) > EPSILON)
            return portal.crossingFraction(origin, end, 0);
        return portal.signedDistance(end) < -EPSILON && facing(portal, role, origin, dimension, history) ? 0
            : Double.NaN;
    }
}
