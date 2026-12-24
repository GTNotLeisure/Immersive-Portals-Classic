package dev.immersiveportals.classic.client.render;

import java.util.function.BiConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.IBlockAccess;

import dev.immersiveportals.classic.client.ActorMotion;
import dev.immersiveportals.classic.client.SceneActors;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.Rect2D;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.math.Warp;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.travel.PortalProjectiles;

public class PortalActorSlice {

    private final PortalSnapshot portal;
    private final boolean fromExit;
    private final Warp transform;
    private final float partial;
    private final Vec3D sourceEye;
    private final Vec3D travelNormal;

    @FunctionalInterface
    protected interface Collector {

        void accept(Entity entity, IBlockAccess snapshot, ActorMotion.Sample sample);
    }

    public PortalActorSlice(PortalSnapshot portal, boolean fromExit, float partial) {
        this(portal, fromExit, partial, null);
    }

    public PortalActorSlice(PortalSnapshot portal, boolean fromExit, float partial, Vec3D eye) {
        this.portal = portal;
        this.fromExit = fromExit;
        this.transform = fromExit ? portal.warp()
            .inverse() : portal.warp();
        this.partial = partial;
        sourceEye = eye == null || fromExit || !portal.drawsBothSides() ? eye
            : transform.inverse()
                .applyPoint(eye);
        var normal = portal.frame()
            .normal();
        travelNormal = portal.curved() ? null
            : fromExit ? portal.warp()
                .applyDirection(normal) : normal;
    }

    public Warp transform() {
        return transform;
    }

    /*
     * Sample the visible side when the projected eye still lies behind the wall.
     */
    protected Vec3D projectedEye(Vec3D eye) {
        var entry = fromExit ? transform.applyPoint(eye) : eye;
        var plane = portal.curved() ? portal.tangentAt(entry)
            .plane() : portal.plane();
        double side = fromExit ? 1 : -1;
        if (portal.drawsBothSides() && sourceEye != null && plane.signedDistance(sourceEye) < 0) side = -side;
        double inset = fromExit ? 0.001 : 0.001 / transform.scale();
        if (portal.shape() instanceof CylinderShape cylinder)
            inset = Math.min(inset, Math.abs(cylinder.radius()) * 0.5);
        double distance = side * plane.signedDistance(entry);
        if (distance < inset) entry = entry.addScaled(plane.normal(), side * (inset - distance));
        return fromExit ? entry : transform.applyPoint(entry);
    }

    public void collect(Minecraft client, PortalTerrain terrain, BiConsumer<Entity, IBlockAccess> accept) {
        collect(client, terrain, false, accept);
    }

    protected void collect(Minecraft client, PortalTerrain terrain, boolean includeViewer,
        BiConsumer<Entity, IBlockAccess> accept) {
        collect(client, terrain, includeViewer, (entity, snapshot, sample) -> accept.accept(entity, snapshot));
    }

    protected void collect(Minecraft client, PortalTerrain terrain, boolean includeViewer, Collector accept) {
        if (portal.hasFlag(PortalFlags.MIRROR) || portal.hasFlag(PortalFlags.CLOSING)
            || !portal.hasFlag(PortalFlags.TELEPORTABLE)) return;
        int dimension = Integer.parseInt(fromExit ? portal.targetDimension() : portal.dimension());
        var area = (fromExit ? portal.exitBounds() : portal.bounds()).inflate(1.5);
        boolean local = dimension == client.theWorld.provider.dimensionId;
        var viewer = PortalPlayerPass.actor(client);
        if (local) {
            /*
             * Both cuts use the same local player even when the native entity list is changing.
             */
            if (viewer != null) {
                if (!fromExit && PortalPlayerPass.crossing(viewer, portal))
                    accept.accept(viewer, null, ActorMotion.sample(viewer, partial));
                else collect(viewer, area, null, null, accept);
            }
            /*
             * Chunk collision queries use end positions and may return both a parent and its parts.
             */
            for (var entity : client.theWorld.getLoadedEntityList()) {
                if (PortalPlayerPass.replaces(viewer, entity) || entity.worldObj != client.theWorld
                    || !entity.addedToChunk && entity != client.renderViewEntity) continue;
                if (!includeViewer && entity == client.renderViewEntity && client.gameSettings.thirdPersonView == 0)
                    continue;
                collect(entity, area, null, null, accept);
            }
        }
        var snapshot = terrain.blocks(dimension);
        if (snapshot == null) return;
        var live = local ? client.theWorld : null;
        for (var entity : terrain.entities(dimension)) {
            if (!PortalPlayerPass.replaces(viewer, entity)) collect(entity, area, snapshot, live, accept);
        }
    }

    private void collect(Entity entity, Box3D area, IBlockAccess snapshot, WorldClient live, Collector accept) {
        if (!present(entity)) return;
        var sample = ActorMotion.sample(entity, partial);
        var bounds = body(entity, partial, 0, area, sample);
        if (bounds == null || !validPose(entity) || live != null && SceneActors.nativeVisible(live, entity, false))
            return;
        if (crosses(entity, bounds)) accept.accept(entity, snapshot, sample);
    }

    /**
     * A modded entity may have an uninitialized position or bounding box for a single frame.
     */
    public static boolean renderable(Entity entity) {
        return present(entity) && validPose(entity);
    }

    private static boolean present(Entity entity) {
        return !entity.isDead && entity.boundingBox != null && !ActorMotion.retired(entity);
    }

    private static boolean validPose(Entity entity) {
        var box = entity.boundingBox;
        return ordered(box.minX, box.maxX) && ordered(box.minY, box.maxY)
            && ordered(box.minZ, box.maxZ)
            && Double.isFinite(entity.posX)
            && Double.isFinite(entity.posY)
            && Double.isFinite(entity.posZ)
            && Float.isFinite(entity.rotationYaw)
            && Float.isFinite(entity.rotationPitch)
            && Float.isFinite(entity.prevRotationYaw)
            && Float.isFinite(entity.prevRotationPitch)
            && (entity.ticksExisted == 0 || Double.isFinite(entity.lastTickPosX - entity.posX)
                && Double.isFinite(entity.lastTickPosY - entity.posY)
                && Double.isFinite(entity.lastTickPosZ - entity.posZ));
    }

    private static boolean ordered(double min, double max) {
        return min <= max && Double.isFinite(max - min);
    }

    public static Box3D body(Entity entity, float partial) {
        return body(entity, partial, 0);
    }

    public static Box3D body(Entity entity, float partial, double margin) {
        return body(entity, partial, margin, null);
    }

    public static Box3D visibleBody(Entity entity, float partial) {
        if (entity.boundingBox == null) return null;
        var sample = ActorMotion.sample(entity, partial);
        if (sample == null && !PortalPlayerPass.handingOff(entity)) return null;
        return body(entity, partial, modelMargin(entity), null, sample);
    }

    private static double modelMargin(Entity entity) {
        return entity instanceof EntityLivingBase ? Math.max(0.35, entity.width * 0.6) : 0.25;
    }

    protected static Box3D body(Entity entity, float partial, double margin, Box3D area) {
        return body(entity, partial, margin, area, ActorMotion.sample(entity, partial));
    }

    protected static Box3D body(Entity entity, float partial, double margin, Box3D area, ActorMotion.Sample sample) {
        var box = entity.boundingBox;
        var adjusted = sample != null && sample.adjusted() ? sample.body(entity, box)
            : entity instanceof EntityClientPlayerMP viewer ? PortalPlayerPose.body(viewer, partial) : null;
        if (adjusted != null) {
            adjusted = adjusted.inflate(margin);
            return area == null || area.intersects(adjusted) ? adjusted : null;
        }
        var point = sample == null ? null : sample.position();
        boolean history = entity.ticksExisted != 0;
        double t = 1.0 - partial;
        double dx = point != null ? point.x() - entity.posX : history ? (entity.lastTickPosX - entity.posX) * t : 0;
        double x0 = box.minX + dx - margin, x1 = box.maxX + dx + margin;
        if (area != null && (x0 >= area.maxX() || x1 <= area.minX())) return null;
        double dz = point != null ? point.z() - entity.posZ : history ? (entity.lastTickPosZ - entity.posZ) * t : 0;
        double z0 = box.minZ + dz - margin, z1 = box.maxZ + dz + margin;
        if (area != null && (z0 >= area.maxZ() || z1 <= area.minZ())) return null;
        double dy = point != null ? point.y() - entity.posY : history ? (entity.lastTickPosY - entity.posY) * t : 0;
        double y0 = box.minY + dy - margin, y1 = box.maxY + dy + margin;
        if (area != null && (y0 >= area.maxY() || y1 <= area.minY())) return null;
        return new Box3D(x0, y0, z0, x1, y1, z1);
    }

    protected boolean intersects(Entity entity, Box3D area, ActorMotion.Sample sample) {
        if (!fromExit && PortalPlayerPass.crossing(entity, portal)) return true;
        var body = body(entity, partial, 0, area, sample);
        return body != null && crosses(entity, body);
    }

    private boolean crosses(Entity entity, Box3D body) {
        var box = entity.boundingBox;
        double dx = box.minX - body.minX(), dy = box.minY - body.minY(), dz = box.minZ - body.minZ();
        var normal = travelNormal;
        double travel = normal == null ? Math.sqrt(dx * dx + dy * dy + dz * dz)
            : Math.abs(dx * normal.x() + dy * normal.y() + dz * normal.z());
        /*
         * Transfer uses the entity's eye, which can stay on the near side after its center crosses a slope.
         */
        if (normal == null || Math.abs(normal.y()) > 1.0e-6) {
            double height = entity instanceof EntityPlayer ? ActorMotion.eyeOffset(entity)
                : PortalProjectiles.referenceHeight(entity);
            double offset = entity.posY - (box.minY + box.maxY) * 0.5 + height;
            if (Double.isFinite(offset)) travel += Math.abs(normal == null ? offset : normal.y() * offset);
        }
        /*
         * Heads, horns, swinging arms and held items can extend well beyond the collision box.
         */
        if (fromExit) body = transform.applyBox(body);
        return intersects(body, modelMargin(entity), travel);
    }

    /**
     * Use a conservative local footprint to skip distant parts of a foreground draw.
     */
    public Rect2D footprint(Entity entity) {
        return footprint(entity, ActorMotion.sample(entity, partial));
    }

    protected Rect2D footprint(Entity entity, ActorMotion.Sample sample) {
        var box = body(entity, partial, Math.max(1.0, entity.width), null, sample);
        if (fromExit) box = transform.applyBox(box);
        var frame = portal.frame();
        var center = frame.toLocal(box.center());
        var half = box.halfExtents();
        double u = extent(half, frame.axisU()), v = extent(half, frame.axisV());
        return new Rect2D(center.x() - u, center.y() - v, center.x() + u, center.y() + v);
    }

    public boolean intersects(Box3D body, double margin, double travel) {
        var point = body.center();
        var half = body.halfExtents();
        if (!point.isFinite() || !half.isFinite() || !Double.isFinite(margin)) return false;
        double scale = fromExit ? transform.scale() : 1;
        if (portal.curved()) {
            double side = portal.signedDistance(point) * (fromExit ? -1 : 1);
            /*
             * Opposite generators of the same tube can face opposite ways from this eye.
             */
            if (portal.drawsBothSides() && sourceEye != null
                && portal.tangentAt(point)
                    .signedDistance(sourceEye) < 0)
                side = -side;
            if ((!portal.drawsBothSides() || sourceEye != null) && side < -.08 - travel * scale) return false;
            /*
             * A single tangent can miss a body spanning the cylinder seam or enclosing the axis.
             */
            return portal.distanceTo(point) <= half.length() + margin * scale;
        }
        var frame = portal.frame();
        var center = frame.toLocal(point);
        if (!center.isFinite()) return false;
        double distance = fromExit ? -center.z() : center.z();
        double depth = extent(half, frame.normal());
        if (distance > depth + margin * scale) return false;
        double sinkAllowance = Math.abs(
            frame.normal()
                .y())
            > 0.99999 ? depth + 0.15 : 0.08;
        if (distance < -sinkAllowance - travel * scale) return false;
        double u = center.x(), v = center.y();
        var shape = portal.shape();
        if (shape.contains(u, v)) return true;
        double du = extent(half, frame.axisU()) + margin * scale;
        double dv = extent(half, frame.axisV()) + margin * scale;
        return ordered(u - du, u + du) && ordered(v - dv, v + dv)
            && shape.overlaps(new Rect2D(u - du, v - dv, u + du, v + dv));
    }

    private static double extent(Vec3D half, Vec3D axis) {
        return Math.abs(axis.x()) * half.x() + Math.abs(axis.y()) * half.y() + Math.abs(axis.z()) * half.z();
    }
}
