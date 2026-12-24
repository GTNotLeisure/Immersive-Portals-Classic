package dev.immersiveportals.classic.client.render;

import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;

import dev.immersiveportals.classic.client.ActorMotion;
import dev.immersiveportals.classic.core.geom.AnnulusShape;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class PortalActorClip {

    private final PortalSnapshot portal;
    private final PortalActorSlice slice;
    private final Box3D area;
    private final Vec3D eye;
    private final boolean target;

    protected static boolean enabled(PortalSnapshot portal) {
        return portal != null && portal.hasFlag(PortalFlags.VISIBLE | PortalFlags.TELEPORTABLE)
            && !portal.hasFlag(PortalFlags.MIRROR)
            && !portal.hasFlag(PortalFlags.CLOSING);
    }

    protected PortalActorClip(PortalSnapshot portal, boolean target, Vec3D eye, float partial) {
        this.portal = portal;
        this.target = target;
        this.eye = eye;
        /*
         * The collector expects the observer on the opposite side to orient a two-sided tube.
         */
        Vec3D other = null;
        if (portal.drawsBothSides()) {
            var warp = target ? portal.warp()
                .inverse() : portal.warp();
            other = warp.applyPoint(eye);
        }
        slice = new PortalActorSlice(portal, target, partial, other);
        area = (target ? portal.exitBounds() : portal.bounds()).inflate(1.5);
    }

    protected PortalSnapshot portal() {
        return portal;
    }

    protected static boolean analytic(PortalSnapshot portal) {
        return portal.curved() || portal.shape() instanceof AnnulusShape || portal.shape() instanceof FramelessShape;
    }

    protected PortalCurveClip nativeBody(Entity entity, ActorMotion.Sample sample) {
        if (!slice.intersects(entity, area, sample)) return null;
        PortalBodyClip.Part part = null;
        if (!analytic(portal)) {
            var contour = PortalBodyClip.contour(portal.shape());
            var parts = contour.parts(true);
            part = parts.size() == 1 ? parts.get(0) : contour.around(slice.footprint(entity, sample));
            if (part == null) return null;
        }
        var origin = target ? eye
            : new Vec3D(RenderManager.renderPosX, RenderManager.renderPosY, RenderManager.renderPosZ);
        return PortalCurveClip.actor(portal, part, eye, origin, target, true);
    }
}
