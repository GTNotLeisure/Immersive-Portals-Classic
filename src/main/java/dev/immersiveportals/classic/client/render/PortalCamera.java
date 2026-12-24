package dev.immersiveportals.classic.client.render;

import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;

import net.minecraft.entity.EntityLivingBase;

import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;

import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.LookAngles;
import dev.immersiveportals.classic.core.math.Mat3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;
import dev.immersiveportals.classic.core.plan.ViewCone;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class PortalCamera {

    private final Vec3D eye;
    private final Vec3D forward;
    private final Matrix4f rotation;
    private final Matrix4f lens;
    private final Matrix4f projection;
    private final Matrix4f clip;
    private final Vector4f[] planes = new Vector4f[6];
    private final boolean mirrored;
    private final boolean curvedExit;
    private final PortalSnapshot curvedBoundary;
    private final double distanceScale;
    private Matrix4f terrainClip;
    private Vector4f aperture;

    private PortalCamera(Vec3D eye, Matrix4f rotation, Matrix4f lens, Matrix4f projection, boolean mirrored,
        double distanceScale, boolean curvedExit) {
        this(eye, rotation, lens, projection, mirrored, distanceScale, curvedExit, null);
    }

    private PortalCamera(Vec3D eye, Matrix4f rotation, Matrix4f lens, Matrix4f projection, boolean mirrored,
        double distanceScale, boolean curvedExit, PortalSnapshot curvedBoundary) {
        this.curvedExit = curvedExit;
        this.curvedBoundary = curvedBoundary;
        this.eye = eye;
        this.rotation = rotation;
        this.lens = lens;
        this.projection = projection;
        this.mirrored = mirrored;
        this.distanceScale = distanceScale;
        Vector3f direction = new Matrix4f(rotation).invert()
            .transformDirection(new Vector3f(0, 0, -1))
            .normalize();
        forward = new Vec3D(direction.x, direction.y, direction.z);
        clip = new Matrix4f(projection).mul(rotation);
        for (int i = 0; i < planes.length; i++) {
            // The main near plane may be inside the opening while the camera crosses it.
            if (i != Matrix4f.PLANE_NZ || hasExitPlane()) {
                Vector4f plane = clip.frustumPlane(i, new Vector4f());
                // An infinite far plane has no finite normal when looking straight through an exit.
                planes[i] = plane.isFinite() ? plane : null;
            }
        }
    }

    public static PortalCamera capture(EntityLivingBase viewer, float partialTicks, FloatBuffer scratch) {
        Matrix4f lens = readMatrix(GL11.GL_PROJECTION_MATRIX, scratch);
        Matrix4f model = readMatrix(GL11.GL_MODELVIEW_MATRIX, scratch);
        var eye = eye(viewer, partialTicks, new Matrix4f(model));
        return new PortalCamera(eye, model.setTranslation(0, 0, 0), lens, lens, false, 1, false);
    }

    /**
     * Tool overlays only need the modelview transform and do not require a projection or frustum.
     */
    public static Vec3D captureEye(EntityLivingBase viewer, float partialTicks, FloatBuffer scratch) {
        return eye(viewer, partialTicks, readMatrix(GL11.GL_MODELVIEW_MATRIX, scratch));
    }

    private static Vec3D eye(EntityLivingBase viewer, float partialTicks, Matrix4f model) {
        // Vanilla includes the camera boom, view bobbing and the eye offset in MODELVIEW.
        Vector3f offset = model.invert()
            .getTranslation(new Vector3f());
        return new Vec3D(
            viewer.lastTickPosX + (viewer.posX - viewer.lastTickPosX) * partialTicks + offset.x,
            viewer.lastTickPosY + (viewer.posY - viewer.lastTickPosY) * partialTicks + offset.y,
            viewer.lastTickPosZ + (viewer.posZ - viewer.lastTickPosZ) * partialTicks + offset.z);
    }

    private static Matrix4f readMatrix(int name, FloatBuffer scratch) {
        scratch.clear();
        GL11.glGetFloat(name, scratch);
        return new Matrix4f(scratch);
    }

    public PortalCamera through(PortalSnapshot portal) {
        return through(portal, true);
    }

    public PortalCamera through(PortalSnapshot portal, boolean clipAtAperture) {
        Vec3D destination = portal.warp()
            .applyPoint(eye);
        // Mat3D stores rows. Passing the rows as JOML columns gives the inverse orthogonal transform.
        Mat3D q = portal.warp()
            .orthogonal();
        Matrix4f inverse = new Matrix4f(
            (float) q.m00(),
            (float) q.m01(),
            (float) q.m02(),
            0,
            (float) q.m10(),
            (float) q.m11(),
            (float) q.m12(),
            0,
            (float) q.m20(),
            (float) q.m21(),
            (float) q.m22(),
            0,
            0,
            0,
            0,
            1);
        Matrix4f view = new Matrix4f(rotation).mul(inverse);
        // A crossing starts a new depth space at the destination eye. Its root draws with applySky(),
        // so projected children and their terrain must also measure depth in destination blocks.
        double scale = clipAtAperture ? distanceScale / portal.warp()
            .scale() : 1;
        if (!clipAtAperture || portal.curved()) {
            return new PortalCamera(
                destination,
                view,
                lens,
                lens,
                mirrored ^ portal.warp()
                    .mirrored(),
                scale,
                clipAtAperture,
                clipAtAperture ? portal : null);
        }
        var keep = exitNormal(portal);
        Vector4f plane = new Vector4f(
            (float) keep.x(),
            (float) keep.y(),
            (float) keep.z(),
            (float) -exitDepth(portal, keep, destination));
        new Matrix4f(view).invert()
            .transpose()
            .transform(plane);
        Matrix4f oblique = clipAtExit(lens, plane);
        return oblique == null ? null
            : new PortalCamera(
                destination,
                view,
                lens,
                oblique,
                mirrored ^ portal.warp()
                    .mirrored(),
                scale,
                false);
    }

    protected static Vec3D exitNormal(PortalSnapshot portal) {
        return portal.warp()
            .applyDirection(
                portal.frame()
                    .normal())
            .negate();
    }

    protected static double wallInset(PortalSnapshot portal, Vec3D normal, Vec3D point) {
        if (portal.curved() || !portal.hasFlag(PortalFlags.TELEPORTABLE)
            || Math.abs(normal.y()) > 1e-9
            || Math.min(Math.abs(normal.x()), Math.abs(normal.z())) > 1e-9) return 0;
        int axis = normal.dominantAxis();
        double coordinate = point.get(axis);
        double inset = (Math.rint(coordinate) - coordinate) * normal.get(axis);
        return inset > 1e-9 && inset <= PortalSnapshot.WALL_INSET + 1e-9 ? inset : 0;
    }

    /*
     * Shift depth along each view ray. Moving the vertices themselves would widen the opening at grazing angles.
     */
    protected float wallDepth(PortalSnapshot portal, boolean deferred) {
        var frame = portal.frame();
        double inset = wallInset(portal, frame.normal(), frame.origin());
        if (inset == 0) return 0;
        double distance = portal.signedDistance(eye);
        if (distance <= 0) return 0;
        var matrix = deferred ? terrainClip : clip;
        return (float) (matrix.m32() * inset / Math.max(distance - inset, 1e-6));
    }

    private static double exitDepth(PortalSnapshot portal, Vec3D normal, Vec3D eye) {
        var origin = portal.exitOrigin();
        double distance = normal.dot(origin.sub(eye)) + wallInset(portal, normal, origin);
        if (distance <= 0) return 1.0e-4;
        double margin = Math.max(8 * Math.ulp(16f), 4 * Math.ulp((float) distance));
        return Math.max(distance - margin, distance * .5);
    }

    private static Matrix4f clipAtExit(Matrix4f lens, Vector4f plane) {
        // Replace the near plane with the exit. Use the infinite far corner so large portal scales
        // cannot push the exit beyond the main camera's far plane.
        Matrix4f projection = new Matrix4f(lens).m22(-1.0f);
        Matrix4f inverse = new Matrix4f(projection).invert();
        Vector4f corner = new Vector4f();
        float denominator = 0;
        for (int x = -1; x <= 1; x += 2) {
            for (int y = -1; y <= 1; y += 2) {
                inverse.transform(corner.set(x, y, 1, 1));
                denominator = Math.max(denominator, plane.dot(corner));
            }
        }
        if (!(denominator > 1.0e-6f)) {
            return null;
        }
        plane.mul(2.0f / denominator);
        return projection.m02(plane.x - projection.m03())
            .m12(plane.y - projection.m13())
            .m22(plane.z - projection.m23())
            .m32(plane.w - projection.m33());
    }

    public PortalCamera at(Vec3D position) {
        return new PortalCamera(
            position,
            rotation,
            lens,
            projection,
            mirrored,
            distanceScale,
            curvedExit,
            curvedBoundary);
    }

    protected PortalCamera apertureDepth(PortalCamera view, double scale) {
        if (scale == 1 && projection == view.lens) return this;
        var depth = scale == 1 ? view.lens : new Matrix4f(view.lens).scale((float) scale);
        return new PortalCamera(eye, rotation, depth, depth, mirrored, 1, false);
    }

    /**
     * A separate framebuffer can cover the portal's full terrain range without changing main-world depth.
     */
    public PortalCamera forPortalView(float fogEnd) {
        return forPortalView(fogEnd, false);
    }

    protected PortalCamera forPortalView(float fogEnd, boolean isolated) {
        if (lens.m23() != -1 || lens.m33() != 0
            || lens.m02() != 0
            || lens.m12() != 0
            || lens.m03() != 0
            || lens.m13() != 0
            || lens.m22() >= 0) return this;
        /*
         * An isolated shader reconstructs distances in destination blocks and expects unit light directions.
         */
        double scale = isolated && lens.m30() == 0 && lens.m31() == 0 ? 1 : distanceScale;
        float near = lens.perspectiveNear();
        float far = lens.perspectiveFar();
        float required = fogEnd * (float) Math.max(1, scale);
        var extended = lens;
        if (lens.m22() < -1 && near > 0 && far > near && required > far && Float.isFinite(required)) {
            float depth = -2 * near / (required - near);
            extended = new Matrix4f(lens).m22(-1 + depth)
                .m32(required * depth);
        } else if (scale == distanceScale) return this;
        /*
         * The oblique projection already uses an infinite far corner and retains its exact aperture.
         */
        return new PortalCamera(
            eye,
            rotation,
            extended,
            hasExitPlane() ? projection : extended,
            mirrored,
            scale,
            curvedExit,
            curvedBoundary);
    }

    public Vec3D eye() {
        return eye;
    }

    public Vec3D forward() {
        return forward;
    }

    public boolean sameOcclusionView(PortalCamera previous) {
        // A roll can leave both the forward direction and the outer aperture bounds unchanged.
        return eye.distanceSquaredTo(previous.eye) < 0.0004 && forward.dot(previous.forward) > 0.9999
            && lens.equals(previous.lens)
            && rotation.equals(previous.rotation, 0.001f);
    }

    /** Vanilla's billboard API has no horizontal Y component. Recover heading from the lens at the two poles. */
    public Vec3D particleRight() {
        var axis = Vec3D.UNIT_Y.cross(forward);
        if (axis.lengthSquared() > 1e-10) return axis.normalized();
        var right = billboardRight();
        var horizontal = new Vec3D(right.x(), 0, right.z());
        return horizontal.lengthSquared() > 1e-10 ? horizontal.normalized() : Vec3D.UNIT_X;
    }

    private Vec3D billboardRight() {
        double sign = mirrored ? 1 : -1;
        return new Vec3D(sign * rotation.m00(), sign * rotation.m10(), sign * rotation.m20());
    }

    /**
     * Shadow submissions use the viewer's orientation for billboards and keep the live sun matrices untouched.
     */
    protected static PortalCamera shadow(Vec3D origin, float yaw, float pitch) {
        var rotation = new Matrix4f().rotateX((float) Math.toRadians(pitch))
            .rotateY((float) Math.toRadians(yaw + 180));
        var lens = new Matrix4f();
        return new PortalCamera(origin, rotation, lens, lens, false, 1, false);
    }

    /** A vertical look direction has no azimuth. Use the actual camera axis, including any portal rotation. */
    public float actorYaw(Vec3D direction, Warp toActor) {
        if (direction.x() * direction.x() + direction.z() * direction.z() > 1e-10)
            return (float) LookAngles.yawOf(direction, 0);
        var right = billboardRight();
        if (toActor != null) right = toActor.applyDirection(right);
        return (float) Math.toDegrees(Math.atan2(right.z(), right.x()));
    }

    public boolean hasExitPlane() {
        return projection != lens;
    }

    /**
     * A child may render at a different resolution. Store normalized rays without retaining the parent snapshot.
     */
    public float[] projectedBoundary(float[] reuse, boolean deferred) {
        if (curvedBoundary == null) return null;
        if (deferred && terrainClip == null) prepareTerrainProjection();
        var rays = reuse == null ? new float[PortalCurveShader.STRIDE] : reuse;
        PortalCurveShader.encode(rays, 0, curvedBoundary, eye, false, deferred ? terrainClip : clip, 0, 0, 1, 1, true);
        return rays;
    }

    public void project(Vec3D point, Vector4f result) {
        clip.transform(
            result.set((float) (point.x() - eye.x()), (float) (point.y() - eye.y()), (float) (point.z() - eye.z()), 1));
    }

    /**
     * Deferred depth always belongs to the main lens, including portals seen through a scaled opening.
     */
    public Vector4f prepareTerrainProjection() {
        if (terrainClip == null) {
            terrainClip = new Matrix4f(lens).mul(rotation)
                .scale((float) distanceScale);
            var near = planes[Matrix4f.PLANE_NZ];
            if (near != null) {
                aperture = new Matrix4f(terrainClip).invert()
                    .transpose()
                    .transform(new Vector4f(near));
            }
        }
        return aperture;
    }

    public void projectRelative(float x, float y, float z, boolean deferred, Vector4f result) {
        if (deferred && terrainClip == null) prepareTerrainProjection();
        (deferred ? terrainClip : clip).transform(result.set(x, y, z, 1));
    }

    public void projectTerrain(Vec3D point, Vector4f result) {
        if (terrainClip == null) prepareTerrainProjection();
        terrainClip.transform(
            result.set((float) (point.x() - eye.x()), (float) (point.y() - eye.y()), (float) (point.z() - eye.z()), 1));
    }

    public int visibleSections(ViewCone cone, int x, int z, int levels) {
        levels &= 0xffff;
        if (levels == 0) return 0;
        if ((levels & (levels - 1)) == 0) {
            int y = Integer.numberOfTrailingZeros(levels) << 4;
            return intersects(x, y, z, x + 16, y + 16, z + 16) && cone.mayContain(x, y, z, x + 16, y + 16, z + 16)
                ? levels
                : 0;
        }
        for (var plane : planes) {
            if (plane == null) continue;
            double dx = plane.x * ((plane.x < 0 ? x : x + 16) - eye.x());
            double dz = plane.z * ((plane.z < 0 ? z : z + 16) - eye.z());
            levels = clipLevels(levels, dx, dz, eye.y(), plane.y, plane.y < 0 ? 0 : 16, plane.w, -0.001);
            if (levels == 0) return 0;
        }
        for (var plane : cone.planes()) {
            var point = plane.point();
            var normal = plane.normal();
            double dx = (x + 8.0 - point.x()) * normal.x();
            double dz = (z + 8.0 - point.z()) * normal.z();
            double radius = Math.abs(normal.x()) * 8 + Math.abs(normal.y()) * 8 + Math.abs(normal.z()) * 8;
            levels = clipLevels(levels, dx, dz, point.y(), normal.y(), 8, 0, -radius);
            if (levels == 0) return 0;
        }
        return levels;
    }

    /**
     * Keep the box-test operation order at nearly horizontal planes and shared boundaries.
     */
    private static int clipLevels(int levels, double dx, double dz, double origin, double slope, int offset,
        double constant, double limit) {
        int bottom = Integer.numberOfTrailingZeros(levels);
        int top = 31 - Integer.numberOfLeadingZeros(levels);
        int inside = slope < 0 ? bottom : top;
        if (dx + (inside * 16 + offset - origin) * slope + dz + constant < limit) return 0;
        if (bottom == top || slope == 0) return levels;
        int outside = slope < 0 ? top : bottom;
        if (dx + (outside * 16 + offset - origin) * slope + dz + constant >= limit) return levels;
        while (Math.abs(inside - outside) > 1) {
            int middle = (inside + outside) >>> 1;
            if (dx + (middle * 16 + offset - origin) * slope + dz + constant < limit) outside = middle;
            else inside = middle;
        }
        return levels & (slope < 0 ? (2 << inside) - 1 : -1 << inside);
    }

    public boolean intersects(Box3D box) {
        return intersects(box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());
    }

    public boolean intersects(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        for (Vector4f plane : planes) {
            if (plane == null) {
                continue;
            }
            double d = plane.x * ((plane.x < 0 ? minX : maxX) - eye.x())
                + plane.y * ((plane.y < 0 ? minY : maxY) - eye.y())
                + plane.z * ((plane.z < 0 ? minZ : maxZ) - eye.z())
                + plane.w;
            if (d < -0.001) {
                return false;
            }
        }
        return true;
    }

    public void apply(FloatBuffer scratch) {
        apply(scratch, projection);
    }

    public void applyTerrain(FloatBuffer scratch, DoubleBuffer clipEquation, PortalSnapshot portal) {
        // Deferred packs reconstruct world positions from the main lens. Keep it unchanged and
        // ask the active terrain program to clip only the geometry in front of the exit.
        apply(scratch, lens);
        if (distanceScale != 1) GL11.glScaled(distanceScale, distanceScale, distanceScale);
        if (portal.curved()) {
            GL11.glDisable(GL11.GL_CLIP_PLANE0);
            return;
        }
        var normal = exitNormal(portal);
        clipEquation.clear();
        clipEquation.put(normal.x())
            .put(normal.y())
            .put(normal.z())
            .put(-exitDepth(portal, normal, eye))
            .flip();
        GL11.glClipPlane(GL11.GL_CLIP_PLANE0, clipEquation);
        GL11.glEnable(GL11.GL_CLIP_PLANE0);
    }

    /**
     * Exports the camera's non-oblique projection matrix for screen-space effects.
     */
    public void writeLens(FloatBuffer projectionOut) {
        lens.get(projectionOut.clear());
    }

    /** Export the projection and world-unit scale of the actual depth attachment. */
    public float writeDepthLens(FloatBuffer projectionOut, boolean deferred) {
        (deferred ? lens : projection).get(projectionOut.clear());
        return deferred ? (float) distanceScale : 1;
    }

    /**
     * Export the non-oblique lens used for deferred depth reconstruction.
     */
    public void writeView(FloatBuffer projectionOut, FloatBuffer modelOut) {
        lens.get(projectionOut.clear());
        // Match applyTerrain's scaled positions, so inverse G-buffer transforms reconstruct the
        // same destination coordinates used by the unscaled light camera. Crossing uses applySky.
        if ((hasExitPlane() || curvedExit) && distanceScale != 1) new Matrix4f(rotation).scale((float) distanceScale)
            .get(modelOut.clear());
        else rotation.get(modelOut.clear());
    }

    public void applySky(FloatBuffer scratch) {
        apply(scratch, lens);
    }

    private void apply(FloatBuffer scratch, Matrix4f matrix) {
        GL11.glMatrixMode(GL11.GL_PROJECTION);
        scratch.clear();
        GL11.glLoadMatrix(matrix.get(scratch));
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glLoadMatrix(rotation.get(scratch));
        applyWinding();
    }

    public void applyWinding() {
        GL11.glFrontFace(mirrored ? GL11.GL_CW : GL11.GL_CCW);
    }
}
