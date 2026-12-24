package dev.immersiveportals.classic.client.render;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.EntityLivingBase;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GLContext;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.ViewPlanner;
import dev.immersiveportals.classic.core.portal.PortalEdge;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class PortalBorder implements AutoCloseable {

    private final List<PortalRim> rims = new ArrayList<>();
    private final List<PortalSnapshot> ordered = new ArrayList<>();
    private boolean unsupported;

    public void draw(EntityLivingBase viewer, PortalCamera camera, List<ViewPlanner.Node> roots, float partialTicks) {
        edges(viewer, camera, roots, partialTicks, false, false);
        if (RenderManager.debugBoundingBox) drawDebugHitboxes(viewer, roots, partialTicks);
    }

    private PortalRim rim(int depth) {
        while (rims.size() <= depth) rims.add(new PortalRim());
        return rims.get(depth);
    }

    private void edges(EntityLivingBase viewer, PortalCamera camera, List<ViewPlanner.Node> nodes, float partialTicks,
        boolean nested, boolean deferred) {
        var preference = PortalConfig.portalBorder;
        var eye = camera.eye();
        double seconds = (viewer.ticksExisted + (double) partialTicks) * .05;
        for (var node : nodes) {
            var portal = node.portal();
            if (PortalEdge.of(portal.flags())
                .resolve(preference) != PortalEdge.OFF || portal.hasFlag(PortalFlags.EDGE_FLOW)) ordered.add(portal);
        }
        if (ordered.isEmpty()) return;
        PortalRim active = null;
        try {
            if (ordered.size() > 1) ordered.sort(Comparator.comparingDouble(p -> p.distanceTo(eye)));
            for (var portal : ordered) {
                double distance = portal.distanceTo(eye);
                double incidence = Math.abs(portal.signedDistance(eye));
                if (incidence <= 1e-5 || distance > 256) continue;
                float alpha = (float) Math.min(1, Math.min(incidence / .038, (256 - distance) / 32));
                var resolved = PortalEdge.of(portal.flags())
                    .resolve(preference);
                boolean ember = resolved == PortalEdge.EMBER;
                boolean flow = portal.hasFlag(PortalFlags.EDGE_FLOW);
                boolean geometry = resolved != PortalEdge.OFF;
                if (ember && OpenGlHelper.openGL21 && !unsupported) {
                    try {
                        if (active == null) {
                            active = rim(
                                nested ? nodes.get(0)
                                    .depth() - 1 : 0);
                            active.beginFrame(camera, nodes, deferred);
                        }
                        active.draw(camera, portal, seconds, alpha);
                        geometry = false;
                    } catch (RuntimeException | LinkageError failure) {
                        unsupported = true;
                        if (active != null) active.close();
                        ImmersivePortals.LOG.warn("Falling back to geometric portal edges", failure);
                    }
                }
                if (!geometry && !flow) continue;
                var parent = nested ? nodes.get(0)
                    .parent() : null;
                try (var clip = parent == null ? null : PortalCurveClip.enter(parent.portal(), eye, false);
                    var guide = nested ? new WorldGuide(eye) : new WorldGuide(viewer, partialTicks)) {
                    if (GLContext.getCapabilities().OpenGL14) GL14.glBlendEquation(GL14.GL_FUNC_ADD);
                    if (portal.shape() instanceof FramelessShape) {
                        frameless(guide, portal, eye, alpha, geometry, ember, flow, seconds);
                        continue;
                    }
                    var frame = guide.relative(portal.frame());
                    if (geometry) outline(frame, portal, eye, alpha, ember);
                    if (flow) edgeFlow(guide, frame, portal, eye, alpha, seconds);
                }
            }
        } finally {
            if (active != null) active.endFrame();
            ordered.clear();
        }
    }

    /**
     * Renders F3+B debug hitboxes for all visible portals: white 3D bounding volume cube,
     * cyan aperture contour, blue outward facing normal vector, and red/green U/V axis ticks.
     */
    public void drawDebugHitboxes(EntityLivingBase viewer, List<ViewPlanner.Node> roots, float partialTicks) {
        if (roots.isEmpty()) return;
        try (var guide = new WorldGuide(viewer, partialTicks)) {
            GL11.glLineWidth(1.5F);
            for (var node : roots) {
                var portal = node.portal();
                var b = portal.bounds();
                // 1. White bounding-box wireframe (expanded slightly on thin flat portals so volume is clearly visible)
                double minX = b.minX(), maxX = b.maxX();
                double minY = b.minY(), maxY = b.maxY();
                double minZ = b.minZ(), maxZ = b.maxZ();
                if (maxX - minX < 0.06) {
                    minX -= 0.03;
                    maxX += 0.03;
                }
                if (maxY - minY < 0.06) {
                    minY -= 0.03;
                    maxY += 0.03;
                }
                if (maxZ - minZ < 0.06) {
                    minZ -= 0.03;
                    maxZ += 0.03;
                }
                GL11.glColor4f(1.0F, 1.0F, 1.0F, 0.9F);
                GL11.glBegin(GL11.GL_LINES);
                // Bottom face
                guide.point(minX, minY, minZ);
                guide.point(maxX, minY, minZ);
                guide.point(maxX, minY, minZ);
                guide.point(maxX, minY, maxZ);
                guide.point(maxX, minY, maxZ);
                guide.point(minX, minY, maxZ);
                guide.point(minX, minY, maxZ);
                guide.point(minX, minY, minZ);
                // Top face
                guide.point(minX, maxY, minZ);
                guide.point(maxX, maxY, minZ);
                guide.point(maxX, maxY, minZ);
                guide.point(maxX, maxY, maxZ);
                guide.point(maxX, maxY, maxZ);
                guide.point(minX, maxY, maxZ);
                guide.point(minX, maxY, maxZ);
                guide.point(minX, maxY, minZ);
                // Vertical pillars
                guide.point(minX, minY, minZ);
                guide.point(minX, maxY, minZ);
                guide.point(maxX, minY, minZ);
                guide.point(maxX, maxY, minZ);
                guide.point(maxX, minY, maxZ);
                guide.point(maxX, maxY, maxZ);
                guide.point(minX, minY, maxZ);
                guide.point(minX, maxY, maxZ);
                GL11.glEnd();

                // 2. Cyan aperture outline
                var frame = portal.frame();
                var outline = PortalOutline.of(portal.shape());
                GL11.glColor4f(0.2F, 0.95F, 1.0F, 0.95F);
                GL11.glBegin(GL11.GL_LINES);
                for (var edge : outline.segments()) {
                    guide.point(worldPoint(portal, edge.u(), edge.v(), 0.005));
                    guide.point(
                        worldPoint(
                            portal,
                            edge.u() + edge.du() * edge.length(),
                            edge.v() + edge.dv() * edge.length(),
                            0.005));
                }
                GL11.glEnd();

                // 3. Facing normal vector (blue, like vanilla entity look ray) + U (red) & V (green) orientation axes
                Vec3D o = frame.origin();
                Vec3D n = frame.normal();
                Vec3D u = frame.axisU();
                Vec3D v = frame.axisV();
                double axisLen = Math.max(
                    0.4,
                    Math.min(
                        1.2,
                        Math.min(
                            portal.shape()
                                .bounds()
                                .width(),
                            portal.shape()
                                .bounds()
                                .height())
                            * 0.45));
                GL11.glLineWidth(2.0F);
                GL11.glBegin(GL11.GL_LINES);
                // Normal arrow (blue)
                GL11.glColor4f(0.25F, 0.55F, 1.0F, 1.0F);
                Vec3D nTip = o.addScaled(n, axisLen * 1.4);
                guide.point(o);
                guide.point(nTip);
                guide.point(nTip);
                guide.point(
                    o.addScaled(n, axisLen * 1.15)
                        .addScaled(u, axisLen * 0.16));
                guide.point(nTip);
                guide.point(
                    o.addScaled(n, axisLen * 1.15)
                        .addScaled(u, -axisLen * 0.16));
                // U axis (red)
                GL11.glColor4f(1.0F, 0.3F, 0.3F, 0.95F);
                guide.point(o);
                guide.point(o.addScaled(u, axisLen * 0.7));
                // V axis (green)
                GL11.glColor4f(0.3F, 1.0F, 0.3F, 0.95F);
                guide.point(o);
                guide.point(o.addScaled(v, axisLen * 0.7));
                GL11.glEnd();
                GL11.glLineWidth(1.5F);
            }
        }
    }

    /**
     * Draws outlines, ember rims, and edge-flow overlays for nested portals seen inside a parent
     * portal view (including across dimensions), relative to the virtual portal camera's eye.
     */
    public void drawInView(EntityLivingBase viewer, PortalCamera camera, List<ViewPlanner.Node> nodes,
        float partialTicks) {
        drawInView(viewer, camera, nodes, partialTicks, false);
    }

    public void drawInView(EntityLivingBase viewer, PortalCamera camera, List<ViewPlanner.Node> nodes,
        float partialTicks, boolean deferred) {
        if (nodes != null && !nodes.isEmpty()) edges(viewer, camera, nodes, partialTicks, true, deferred);
    }

    private static void frameless(WorldGuide guide, PortalSnapshot portal, Vec3D eye, float alpha, boolean geometry,
        boolean ember, boolean flow, double seconds) {
        var surface = FramelessSurface.of(portal, eye, false);
        if (surface.size() == 0) return;
        GL11.glDisable(GL11.GL_FOG);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
        var frame = portal.frame();
        GL11.glBegin(GL11.GL_QUADS);
        try {
            surface.boundary((a, b) -> {
                var from = a.addScaled(
                    eye.sub(a)
                        .normalized(),
                    .03);
                var to = b.addScaled(
                    eye.sub(b)
                        .normalized(),
                    .03);
                if (geometry) {
                    if (ember) GL11.glColor4f(1, .88F, .63F, alpha);
                    else GL11.glColor4f(.5F, .95F, 1, .85F * alpha);
                    guide.ribbon(from, to, eye, ember ? .0625 : .035);
                }
                if (flow) {
                    var p = a.sub(frame.origin());
                    double angle = Math.atan2(p.dot(frame.axisV()), p.dot(frame.axisU()));
                    double wave = .5 + .5 * Math.sin(angle * 5 - seconds * 4.8);
                    float pulse = (float) (wave * wave);
                    GL11.glColor4f(.35F + .65F * pulse, .80F + .20F * pulse, 1, alpha * (.23F + .69F * pulse));
                    guide.ribbon(from, to, eye, .035 + .035 * pulse);
                }
            });
        } finally {
            GL11.glEnd();
        }
    }

    private static void outline(Frame3D frame, PortalSnapshot portal, Vec3D eye, float alpha, boolean ember) {
        var shape = portal.shape();
        var outline = PortalOutline.of(shape);
        double offset = Math.copySign(.012, portal.signedDistance(eye));
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
        GL11.glLineWidth(ember ? 2 : 1.5F);
        if (ember) GL11.glColor4f(1, .88F, .63F, alpha);
        else GL11.glColor4f(.5F, .95F, 1, .85F * alpha);
        GL11.glBegin(GL11.GL_LINES);
        for (var edge : outline.segments()) {
            vertex(frame, portal, edge.u(), edge.v(), offset);
            vertex(frame, portal, edge.u() + edge.du() * edge.length(), edge.v() + edge.dv() * edge.length(), offset);
        }
        GL11.glEnd();
    }

    /**
     * Draws an independent animated energy pulse flowing around the portal perimeter
     * using thick world-space ribbons so it remains clearly visible on any portal shape
     * and can layer on top of outline, ember, or no base border.
     */
    private static void edgeFlow(WorldGuide guide, Frame3D frame, PortalSnapshot portal, Vec3D eye, float alpha,
        double seconds) {
        var shape = portal.shape();
        var outline = PortalOutline.of(shape);
        double offset = Math.copySign(.018, portal.signedDistance(eye));
        GL11.glDisable(GL11.GL_FOG);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE);
        GL11.glBegin(GL11.GL_QUADS);
        double dist = 0;
        for (var edge : outline.segments()) {
            double len = edge.length();
            int steps = Math.max(2, (int) Math.ceil(len * 5));
            for (int i = 0; i < steps; i++) {
                double t0 = (double) i / steps;
                double t1 = (double) (i + 1) / steps;
                double phase = (dist + len * (t0 + t1) * 0.5) * 1.5 - seconds * 4.8;
                float pulse = (float) Math.pow(0.5 + 0.5 * Math.sin(phase), 2.0);
                float baseGlow = 0.25F + 0.75F * pulse;
                GL11.glColor4f(0.35F + 0.65F * pulse, 0.80F + 0.20F * pulse, 1.0F, alpha * baseGlow * 0.92F);
                Vec3D p0 = worldPoint(portal, edge.u() + edge.du() * len * t0, edge.v() + edge.dv() * len * t0, offset);
                Vec3D p1 = worldPoint(portal, edge.u() + edge.du() * len * t1, edge.v() + edge.dv() * len * t1, offset);
                guide.ribbon(p0, p1, eye, 0.035 + 0.035 * pulse);
            }
            dist += len;
        }
        GL11.glEnd();
    }

    private static Vec3D worldPoint(PortalSnapshot portal, double u, double v, double offset) {
        var frame = portal.frame();
        return portal.shape() instanceof CylinderShape c ? c.point(frame, u, v, offset) : frame.toWorld(u, v, offset);
    }

    private static void vertex(Frame3D frame, PortalSnapshot portal, double u, double v, double offset) {
        var p = portal.shape() instanceof CylinderShape c ? c.point(frame, u, v, offset) : frame.toWorld(u, v, offset);
        GL11.glVertex3d(p.x(), p.y(), p.z());
    }

    @Override
    public void close() {
        rims.forEach(PortalRim::close);
        rims.clear();
        unsupported = false;
        ordered.clear();
    }
}
