package dev.immersiveportals.classic.client.render;

import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.TextureMap;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import dev.immersiveportals.classic.api.client.RenderViews;
import dev.immersiveportals.classic.api.client.ViewInfo;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.roxy.RoxyHierarchy;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.LoadPlanner;
import dev.immersiveportals.classic.core.plan.ViewPlanner;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;

public class PortalTerrainPass implements AutoCloseable {

    protected static final int EXTRA_BODY_DRAWS = 64;
    private final PortalShaders shaders = new PortalShaders();
    private final PortalMeshCache meshes;
    private final PortalTerrain terrain;
    private final PortalTranslucency.Scratch sort;
    private final FloatBuffer matrix = BufferUtils.createFloatBuffer(16);
    private final DoubleBuffer plane = BufferUtils.createDoubleBuffer(4);
    private final DoubleBuffer previousPlane = BufferUtils.createDoubleBuffer(4);
    private final DoubleBuffer previousSides = BufferUtils.createDoubleBuffer(16);
    private final List<PortalSurface> surfaces = new ArrayList<>();
    private final List<Opening> openings = new ArrayList<>();
    private final List<PortalStencil.Opening> masks = new ArrayList<>();
    private final List<Foreground> foreground = new ArrayList<>();
    private final List<Translucent> transparent = new ArrayList<>();
    private final PortalStencil.Landing landingMask = new PortalStencil.Landing();
    private final PortalOcclusion.Landing landingOcclusion = new PortalOcclusion.Landing();
    private Distant distant;
    private Translucent distantLayer;
    private boolean drewDistant;
    private final List<Opening> overlays = new ArrayList<>();
    private final Set<UUID> composed = new HashSet<>();
    private int viewCount;
    private int bodyDraws;
    private float overlayTicks;
    private boolean collecting;

    private record Opening(ViewPlanner.Node node, PortalCamera camera, PortalSurface surface, int dimension, Vec3D exit,
        int radius, boolean crossing, Opening parent) {

        private void enter() {
            if (parent != null) parent.enter();
            var portal = node.portal();
            RenderViews.enter(new ViewInfo(node.depth(), portal, portal.targetDimension(), camera.eye(), false));
        }

        private void exitView() {
            RenderViews.exit();
            if (parent != null) parent.exitView();
        }
    }

    private record Foreground(PortalSnapshot portal, PortalCamera camera, PortalActors actors, float partialTicks,
        List<BodyPart> parts, boolean shader) {}

    private record BodyPart(PortalBodyClip.Part part, PortalActors actors, boolean shader) {}

    private record Translucent(Opening opening, PortalCamera camera, List<PortalSectionMesh> meshes,
        PortalActors actors, float partialTicks, boolean shader) {}

    private record Distant(Vec3D focus, PortalCamera camera, float partialTicks, boolean shader) {}

    protected static Class<?> translucentType() {
        return Translucent.class;
    }

    public PortalTerrainPass(PortalMeshCache meshes, PortalTerrain terrain, PortalTranslucency.Scratch sort) {
        this.meshes = meshes;
        this.terrain = terrain;
        this.sort = sort;
    }

    public boolean composed(UUID face) {
        return composed.contains(face);
    }

    public int count() {
        return viewCount;
    }

    public void reset() {
        distant = null;
        distantLayer = null;
        landingMask.release();
        if (!drewDistant || !PortalHandoff.terrainPending() || !PortalConfig.renderPortals) landingOcclusion.close();
        drewDistant = false;
        finishMeshes();
        viewCount = 0;
        composed.clear();
        foreground.clear();
        openings.clear();
        masks.clear();
        transparent.clear();
        overlays.clear();
    }

    public void begin(Minecraft mc, PortalCamera camera, ViewPlanner.Plan plan, boolean crossing) {
        begin(mc, camera, plan, crossing, false);
    }

    public void begin(Minecraft mc, PortalCamera camera, ViewPlanner.Plan plan, boolean crossing,
        boolean isolateLocal) {
        if (mc.gameSettings.anaglyph) return;
        if (plan.roots()
            .isEmpty()) {
            if (meshes.approaching(mc.theWorld)) shaders.active();
            return;
        }
        if (!shaders.active()) {
            if (PortalConfig.seamlessTravel && Mods.roxyTerrain() && meshes.approaching(mc.theWorld))
                landingMask.warmMain(mc.getFramebuffer());
            return;
        }
        if (PortalConfig.seamlessTravel && Mods.roxyTerrain()) landingMask.warm();
        if (isolateLocal) return;
        String dimension = Integer.toString(mc.theWorld.provider.dimensionId);
        for (var root : plan.roots()) {
            int before = openings.size();
            // The shader pack supplies the sky and volumetrics of one dimension per frame.
            if (!collect(mc, dimension, root, camera, null, crossing)) {
                openings.subList(before, openings.size())
                    .clear();
                masks.subList(before, masks.size())
                    .clear();
            }
        }
        if (!openings.isEmpty() && !shaders.prepare(mc, masks)) openings.clear();
    }

    private boolean collect(Minecraft mc, String id, ViewPlanner.Node node, PortalCamera camera, Opening parent,
        boolean crossing) {
        var portal = node.portal();
        if (!crossing && !camera.intersects(portal.bounds())) return true;
        int index = openings.size();
        if (surfaces.size() <= index) surfaces.add(new PortalSurface());
        var surface = surfaces.get(index);
        if (crossing) {
            if (!surface.projectCrossing(mc, camera, portal)) return true;
        } else if (!surface.project(camera, portal, true)) return true;
        if (!portal.targetDimension()
            .equals(id)) return false;
        int dimension = mc.theWorld.provider.dimensionId;
        var exit = LoadPlanner.streamingFocus(portal, node.eyeInTarget());
        int x = (int) Math.floor(exit.x()) >> 4;
        int z = (int) Math.floor(exit.z()) >> 4;
        boolean live = !mc.theWorld.getChunkFromChunkCoords(x, z)
            .isEmpty();
        if (!live && !terrain.hasColumn(dimension, x, z)) return true;
        var destination = camera.through(portal, !crossing);
        if (destination == null) return true;
        int radius = PortalRenderer.radius(mc, node, camera.eye());
        var opening = new Opening(node, destination, surface, dimension, exit, radius, crossing, parent);
        openings.add(opening);
        masks.add(new PortalStencil.Opening(surface, parent == null ? null : parent.surface(), portal, camera.eye()));
        if (!node.children()
            .isEmpty()) {
            RenderViews.enter(new ViewInfo(node.depth(), portal, portal.targetDimension(), destination.eye(), false));
            try {
                for (var child : node.children()) {
                    if (!collect(mc, id, child, destination, opening, false)) return false;
                }
            } finally {
                RenderViews.exit();
            }
        }
        return true;
    }

    private void beginMeshes(Minecraft mc) {
        if (collecting) return;
        meshes.beginFrame(mc.theWorld, deadline());
        collecting = true;
    }

    private void finishMeshes() {
        if (collecting) {
            collecting = false;
            meshes.endFrame();
        }
    }

    /**
     * Draw protruding bodies before resolving portal depth so nearer local objects can still occlude them.
     */
    public void foreground(Minecraft mc, PortalCamera camera, ViewPlanner.Plan plan, float partialTicks) {
        if (!PortalConfig.renderPortals || !PortalConfig.renderEntities || mc.gameSettings.anaglyph) return;
        bodyDraws = EXTRA_BODY_DRAWS;
        for (var node : plan.roots()) {
            var portal = node.portal();
            var actors = PortalActors.foreground(mc, terrain, portal, camera, partialTicks);
            if (actors == null) continue;
            var layer = new Foreground(
                portal,
                camera,
                actors,
                partialTicks,
                PortalBodyClip.needed(portal.shape()) ? new ArrayList<>() : null,
                shaders.active());
            drawForeground(mc, layer, 0);
            foreground.add(layer);
        }
    }

    private void drawForeground(Minecraft mc, Foreground layer, int pass) {
        if (layer.shader()) {
            shaders.drawSlice(
                mc,
                layer.partialTicks(),
                () -> apply(layer),
                () -> drawBodies(layer, pass),
                pass == 1,
                previousSides);
            return;
        }
        try (var ignored = new PortalRenderState(previousPlane, previousSides)) {
            try {
                apply(layer);
                prepareLayer(mc, layer.partialTicks(), pass, GL11.GL_LEQUAL);
                drawBodies(layer, pass);
            } finally {
                GL11.glDisable(GL11.GL_CLIP_PLANE1);
                GL11.glDisable(GL11.GL_CLIP_PLANE2);
                GL11.glDisable(GL11.GL_CLIP_PLANE3);
                GL11.glDisable(GL11.GL_CLIP_PLANE4);
                PortalCurveClip.finishLayer();
            }
        }
    }

    private void drawBodies(Foreground layer, int pass) {
        if (layer.parts() == null || PortalCurveClip.active()) {
            layer.actors()
                .draw(pass);
            return;
        }
        if (pass != 0) {
            // Repeat exactly the same geometry choices in the translucent pass.
            for (var part : layer.parts()) drawPart(layer, part, pass);
            return;
        }
        var contour = PortalBodyClip.contour(
            layer.portal()
                .shape());
        if (!drawParts(layer, contour.parts(true), true)) drawParts(layer, contour.parts(false), false);
    }

    private boolean drawParts(Foreground layer, List<PortalBodyClip.Part> parts, boolean shader) {
        // The first draw of each entity is already part of the ordinary foreground pass. Bound repeats
        // across all doors, including the fixed-function path where each convex cell needs its own draw.
        int remaining = bodyDraws + layer.actors()
            .actorCount();
        for (var part : parts) {
            if (remaining == 0) break;
            var actors = parts.size() == 1 ? layer.actors()
                : layer.actors()
                    .within(part.bounds());
            if (actors == null || actors.actorCount() > remaining) continue;
            var group = new BodyPart(part, actors, shader);
            if (!drawPart(layer, group, 0)) {
                if (layer.parts()
                    .isEmpty()) return false;
                break;
            }
            layer.parts()
                .add(group);
            remaining -= actors.actorCount();
        }
        bodyDraws = Math.min(bodyDraws, remaining);
        return true;
    }

    private boolean drawPart(Foreground layer, BodyPart group, int pass) {
        var portal = layer.portal();
        var eye = layer.camera()
            .eye();
        if (group.shader()) {
            try (var clip = PortalCurveClip.outline(portal, group.part(), eye)) {
                if (clip == null) return false;
                group.actors()
                    .draw(pass);
            }
        } else {
            applyCell(portal, eye, group.part());
            group.actors()
                .draw(pass);
        }
        return true;
    }

    private void applyCell(PortalSnapshot portal, Vec3D eye, PortalBodyClip.Part part) {
        var frame = portal.frame();
        var local = frame.toLocal(eye);
        if (part.rectangles()) {
            var r = part.bounds();
            putClipPlane(GL11.GL_CLIP_PLANE1, frame.axisU(), local.x() - r.minU());
            putClipPlane(
                GL11.GL_CLIP_PLANE2,
                frame.axisU()
                    .negate(),
                r.maxU() - local.x() - 1e-7);
            putClipPlane(GL11.GL_CLIP_PLANE3, frame.axisV(), local.y() - r.minV());
            putClipPlane(
                GL11.GL_CLIP_PLANE4,
                frame.axisV()
                    .negate(),
                r.maxV() - local.y() - 1e-7);
            return;
        }
        var xy = part.coordinates();
        if (xy.length < 8) GL11.glDisable(GL11.GL_CLIP_PLANE4);
        for (int i = 0; i < xy.length; i += 2) {
            int j = (i + 2) % xy.length;
            double u = xy[i + 1] - xy[j + 1], v = xy[j] - xy[i];
            double length = Math.hypot(u, v);
            u /= length;
            v /= length;
            var normal = frame.axisU()
                .mul(u)
                .addScaled(frame.axisV(), v);
            double distance = u * (local.x() - xy[i]) + v * (local.y() - xy[i + 1]);
            // Opposite edges of adjacent cells have one owner when a model lies on the shared plane.
            if (u < 0 || u == 0 && v < 0) distance -= 1e-7;
            putClipPlane(GL11.GL_CLIP_PLANE1 + i / 2, normal, distance);
        }
    }

    private void apply(Foreground layer) {
        layer.camera()
            .applySky(matrix);
        var portal = layer.portal();
        var eye = layer.camera()
            .eye();
        var frame = portal.frame();
        var normal = frame.normal();
        if (portal.shape() instanceof CylinderShape cylinder) {
            GL11.glDisable(GL11.GL_CLIP_PLANE0);
            if (PortalCurveClip.clipBody(portal, eye)) return;
            // Legacy renderers without a fragment program still have the axis limits and a local tangent.
            var tangent = portal.tangentAt(eye);
            double distance = tangent.signedDistance(eye);
            if (portal.drawsBothSides() && distance < 0) tangent = tangent.reversed();
            putClipPlane(GL11.GL_CLIP_PLANE0, tangent.normal(), tangent.signedDistance(eye) + 0.0005);
            var local = frame.toLocal(eye);
            var bounds = cylinder.bounds();
            putClipPlane(GL11.GL_CLIP_PLANE1, frame.axisV(), local.y() - bounds.minV() + 0.001);
            putClipPlane(
                GL11.GL_CLIP_PLANE2,
                frame.axisV()
                    .negate(),
                bounds.maxV() - local.y() + 0.001);
            // Two half-spaces bound an arc of at most half a turn.
            double half = Math.abs(cylinder.angleRadians()) * .5;
            if (half <= Math.PI * .5) {
                double slope = Math.copySign(Math.sin(half), cylinder.radius());
                double base = slope * (local.z() + cylinder.radius()) + 0.001;
                double offset = Math.cos(half) * (local.x() - bounds.centerU());
                var radial = normal.mul(slope);
                var lateral = frame.axisU()
                    .mul(Math.cos(half));
                putClipPlane(GL11.GL_CLIP_PLANE3, radial.add(lateral), base + offset);
                putClipPlane(GL11.GL_CLIP_PLANE4, radial.sub(lateral), base - offset);
            }
            return;
        }
        putClipPlane(
            GL11.GL_CLIP_PLANE0,
            normal,
            portal.plane()
                .signedDistance(eye) + 0.0005);
        // Clip protruding foreground bodies to the finite portal aperture prism (U/V bounds)
        // so limbs extending past the opening edges never poke through surrounding blocks.
        var rect = portal.shape()
            .bounds();
        var u = frame.axisU();
        var v = frame.axisV();
        Vec3D rel = eye.sub(frame.origin());
        double eyeU = rel.dot(u);
        double eyeV = rel.dot(v);
        putClipPlane(GL11.GL_CLIP_PLANE1, u, eyeU - rect.minU() + 0.001);
        putClipPlane(GL11.GL_CLIP_PLANE2, u.negate(), rect.maxU() - eyeU + 0.001);
        putClipPlane(GL11.GL_CLIP_PLANE3, v, eyeV - rect.minV() + 0.001);
        putClipPlane(GL11.GL_CLIP_PLANE4, v.negate(), rect.maxV() - eyeV + 0.001);
        PortalCurveClip.clipBody(portal, eye);
    }

    private void putClipPlane(int id, Vec3D normal, double distance) {
        plane.clear();
        plane.put(normal.x())
            .put(normal.y())
            .put(normal.z())
            .put(distance)
            .flip();
        GL11.glClipPlane(id, plane);
        GL11.glEnable(id);
    }

    public void compose(Minecraft mc, float partialTicks) {
        if (openings.isEmpty()) return;
        beginMeshes(mc);
        try {
            for (var opening : openings) {
                var node = opening.node();
                var portal = node.portal();
                var camera = opening.camera();
                var eye = camera.eye();
                opening.enter();
                try {
                    var visible = meshes.visible(
                        opening.dimension(),
                        opening.exit(),
                        camera,
                        node.cone(),
                        opening.radius(),
                        portal,
                        opening.crossing());
                    var actors = PortalConfig.renderEntities
                        ? new PortalActors(
                            mc,
                            terrain,
                            portal,
                            camera,
                            node.cone(),
                            opening.dimension(),
                            opening.exit(),
                            opening.radius(),
                            visible,
                            partialTicks)
                        : null;
                    shaders.draw(mc, opening.surface(), partialTicks, () -> {
                        apply(opening);
                        PortalSectionMesh.drawOpaque(visible, eye, null);
                    },
                        actors == null || actors.isEmpty() ? null : () -> actors.draw(0),
                        PortalBlockEffects.has(opening.dimension())
                            ? () -> PortalBlockEffects.draw(mc, camera, opening.dimension(), partialTicks)
                            : null);
                    transparent.add(new Translucent(opening, camera, visible, actors, partialTicks, true));
                    if (opening.parent() == null) composed.add(portal.id());
                    viewCount++;
                } finally {
                    opening.exitView();
                }
            }
        } finally {
            openings.clear();
            if (transparent.isEmpty()) finishMeshes();
        }
    }

    private void apply(Opening opening) {
        if (opening.crossing()) opening.camera()
            .applySky(matrix);
        else {
            var portal = opening.node()
                .portal();
            var camera = opening.camera();
            camera.applyTerrain(matrix, plane, portal);
            PortalCurveClip.install(portal, camera.eye(), false);
        }
    }

    public boolean hasTranslucent() {
        return !transparent.isEmpty() || !foreground.isEmpty();
    }

    public void translucent(Minecraft mc) {
        try {
            // Composite the innermost views first. The arrival layer, if present, belongs to the main eye.
            for (int i = transparent.size() - 1; i >= 0; i--) {
                var layer = transparent.get(i);
                if (layer == distantLayer) {
                    drawDistant(mc, layer, 1);
                    continue;
                }
                if (!layer.shader()) {
                    drawArrival(mc, layer, 1);
                    continue;
                }
                var opening = layer.opening();
                var eye = layer.camera()
                    .eye();
                var weather = opening == null || mc.theWorld.provider.hasNoSky ? null
                    : PortalWeather.create(
                        terrain,
                        opening.dimension(),
                        eye,
                        opening.exit(),
                        mc.theWorld.getRainStrength(layer.partialTicks()));
                if (opening != null) opening.enter();
                try {
                    shaders
                        .drawTranslucent(mc, opening == null ? null : opening.surface(), layer.partialTicks(), () -> {
                            if (opening == null) layer.camera()
                                .applySky(matrix);
                            else apply(opening);
                            drawTransparent(layer.meshes(), eye);
                        },
                            layer.actors() == null || layer.actors()
                                .isEmpty() ? null
                                    : () -> layer.actors()
                                        .draw(1),
                            weather,
                            opening != null && !opening.node()
                                .children()
                                .isEmpty()
                                && layer.meshes()
                                    .stream()
                                    .anyMatch(PortalSectionMesh::hasTranslucent));
                    if (opening != null && !opening.crossing()) {
                        overlayTicks = layer.partialTicks();
                        overlays.add(opening);
                    }
                } finally {
                    if (opening != null) opening.exitView();
                }
            }
            for (var layer : foreground) drawForeground(mc, layer, 1);
        } finally {
            distantLayer = null;
            landingMask.release();
            foreground.clear();
            transparent.clear();
            finishMeshes();
        }
    }

    /**
     * The main pipeline finishes its final pass just before RenderWorldLastEvent.
     */
    public void overlays(Minecraft client) {
        if (overlays.isEmpty()) return;
        try {
            for (var opening : overlays) {
                opening.enter();
                try {
                    shaders.overlays(
                        client,
                        opening.surface(),
                        opening.node(),
                        opening.camera(),
                        opening.dimension(),
                        overlayTicks,
                        matrix,
                        plane);
                } finally {
                    opening.exitView();
                }
            }
        } finally {
            overlays.clear();
        }
    }

    public void arrival(Minecraft mc, float partialTicks) {
        Vec3D focus = PortalHandoff.beginFrame(mc.theWorld);
        if (!PortalConfig.renderPortals) return;
        var local = focus == null ? meshes.localPoint(mc) : null;
        if (focus == null && local == null && !meshes.hasLiveEdges()) return;
        var camera = PortalCamera.capture(mc.renderViewEntity, partialTicks, matrix);
        if (focus != null && focus.distanceSquaredTo(camera.eye()) > 64 * 64) {
            PortalHandoff.invalidateHorizon();
            return;
        }
        boolean active = shaders.active();
        beginMeshes(mc);
        try {
            int radius = Math.min(mc.gameSettings.renderDistanceChunks, PortalConfig.remoteRadius);
            var readiness = new SectionReadiness(mc.theWorld);
            var visible = local == null ? meshes.arriving(focus, camera, radius, readiness)
                : meshes.localMeshes(local, camera, readiness);
            if (focus != null && meshes.hasDistantArrival()) {
                RoxyHierarchy.beginFrame();
                distant = new Distant(focus, camera, partialTicks, active);
            }
            var waiting = meshes.landingTiles();
            if (PortalConfig.renderEntities) readiness.collectLiveTiles(waiting);
            var models = readiness.localModels();
            var actors = PortalConfig.renderEntities && (!waiting.isEmpty() || !models.isEmpty()
                || local == null && PortalHandoff.showActors(mc.theWorld.provider.dimensionId))
                    ? PortalActors.arriving(
                        mc,
                        terrain,
                        camera,
                        focus == null ? camera.eye() : focus,
                        Math.min(4, PortalConfig.remoteRadius),
                        readiness.tileMeshes(visible),
                        partialTicks)
                    : null;
            if (actors != null) actors.mergeLandingTiles(mc.theWorld, camera, waiting, models);
            boolean hasActors = actors != null && !actors.isEmpty();
            if (visible.isEmpty() && !hasActors) return;
            var layer = new Translucent(null, camera, visible, actors, partialTicks, active);
            if (active) {
                shaders.draw(mc, null, partialTicks, () -> {
                    camera.applySky(matrix);
                    /*
                     * A native floor that has already written the same depth owns that pixel during handoff.
                     */
                    GL11.glDepthFunc(GL11.GL_LESS);
                    try {
                        PortalSectionMesh.drawOpaque(visible, camera.eye(), null);
                    } finally {
                        GL11.glDepthFunc(GL11.GL_LEQUAL);
                    }
                }, hasActors ? () -> actors.draw(0) : null);
            } else drawArrival(mc, layer, 0);
            /*
             * A modded entity or tile may draw exclusively in Forge pass one, even on entirely solid terrain.
             */
            var remaining = readiness.translucentMeshes(visible);
            if (hasActors || remaining.stream()
                .anyMatch(PortalSectionMesh::hasTranslucent)) {
                transparent.add(
                    remaining == visible ? layer
                        : new Translucent(null, camera, remaining, actors, partialTicks, active));
            }
        } finally {
            if (distant == null && transparent.isEmpty()) finishMeshes();
        }
    }

    protected boolean hasDistant() {
        return distant != null;
    }

    /*
     * Let Roxy build its native visibility and compose its color before the fallback writes any distant depth.
     */
    protected void afterDistant(Minecraft mc) {
        var pending = distant;
        if (pending == null) return;
        distant = null;
        try {
            if (!PortalHandoff.terrainPending() || !PortalConfig.renderPortals
                || PortalHandoff.pending()
                    && PortalHandoff.destinationPoint(mc.theWorld.provider.dimensionId) != pending.focus()
                || pending.shader() != shaders.active()) return;
            var camera = pending.camera();
            landingOcclusion.nextFrame(pending.focus(), camera);
            drewDistant = true;
            var visible = meshes.arrivingDistant(camera, landingOcclusion);
            if (visible.isEmpty()) return;
            var layer = new Translucent(null, camera, visible, null, pending.partialTicks(), pending.shader());
            drawDistant(mc, layer, 0);
            if (visible.stream()
                .anyMatch(PortalSectionMesh::hasTranslucent)) {
                distantLayer = layer;
                transparent.add(layer);
            }
        } finally {
            if (distantLayer == null) landingMask.release();
            if (transparent.isEmpty()) finishMeshes();
        }
    }

    private void drawDistant(Minecraft mc, Translucent layer, int pass) {
        if (layer.shader()) {
            shaders.drawDistant(mc, layer.partialTicks(), () -> distantGeometry(layer, pass), pass != 0, landingMask);
            return;
        }
        try (var state = new PortalRenderState()) {
            if (pass == 0) landingMask.prepareMain(mc.getFramebuffer(), state.framebuffer());
            prepareLayer(mc, layer.partialTicks(), pass, GL11.GL_LEQUAL);
            landingMask.select();
            distantGeometry(layer, pass);
        }
    }

    private void distantGeometry(Translucent layer, int pass) {
        var camera = layer.camera();
        camera.applySky(matrix);
        if (pass == 0) {
            GL11.glDepthFunc(GL11.GL_LESS);
            try {
                landingOcclusion.drawOpaque(layer.meshes(), camera.eye());
            } finally {
                GL11.glDepthFunc(GL11.GL_LEQUAL);
            }
        } else drawTransparent(layer.meshes(), camera.eye());
    }

    private static long deadline() {
        return System.nanoTime() + (long) (PortalConfig.renderBudgetMs * 1_000_000);
    }

    private void drawArrival(Minecraft mc, Translucent layer, int pass) {
        try (var ignored = new PortalRenderState()) {
            var camera = layer.camera();
            camera.applySky(matrix);
            /*
             * Keep native opaque terrain on depth ties. Translucent overlays must pass at the base face depth.
             */
            prepareLayer(mc, layer.partialTicks(), pass, pass == 0 ? GL11.GL_LESS : GL11.GL_LEQUAL);
            if (pass == 0) {
                PortalSectionMesh.drawOpaque(layer.meshes(), camera.eye(), null);
            } else drawTransparent(layer.meshes(), camera.eye());
            if (layer.actors() != null) {
                if (pass == 0) GL11.glDepthFunc(GL11.GL_LEQUAL);
                layer.actors()
                    .draw(pass);
            }
        }
    }

    private static void prepareLayer(Minecraft mc, float partialTicks, int pass, int depthFunc) {
        mc.entityRenderer.enableLightmap(partialTicks);
        OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
        mc.getTextureManager()
            .bindTexture(TextureMap.locationBlocksTexture);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glDepthFunc(depthFunc);
        GL11.glDepthMask(pass == 0);
        GL11.glEnable(GL11.GL_ALPHA_TEST);
        GL11.glAlphaFunc(GL11.GL_GREATER, 0.1f);
        GL11.glShadeModel(GL11.GL_SMOOTH);
        GL11.glColor4f(1, 1, 1, 1);
        if (pass == 0) GL11.glDisable(GL11.GL_BLEND);
        else {
            GL11.glEnable(GL11.GL_BLEND);
            OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
        }
    }

    private void drawTransparent(List<PortalSectionMesh> visible, Vec3D eye) {
        PortalSectionMesh.drawTranslucent(visible, eye, sort);
    }

    public void failed(Throwable failure) {
        reset();
        shaders.disable(failure);
    }

    @Override
    public void close() {
        landingOcclusion.close();
        landingMask.close();
        shaders.close();
        PortalBodyClip.clear();
        foreground.clear();
        surfaces.clear();
        reset();
    }
}
