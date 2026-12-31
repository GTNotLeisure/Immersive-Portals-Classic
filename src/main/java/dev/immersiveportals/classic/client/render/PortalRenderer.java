package dev.immersiveportals.classic.client.render;

import static com.gtnewhorizon.gtnhlib.client.opengl.GLCaps.FBO;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.culling.Frustrum;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.client.MinecraftForgeClient;
import net.minecraftforge.client.event.RenderBlockOverlayEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.client.event.TextureStitchEvent;
import net.minecraftforge.event.world.WorldEvent;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import com.gtnewhorizon.gtnhlib.client.opengl.GLCaps;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.client.RenderViews;
import dev.immersiveportals.classic.api.client.ViewInfo;
import dev.immersiveportals.classic.client.ActorMotion;
import dev.immersiveportals.classic.client.DoorControls;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.client.PortalTargeting;
import dev.immersiveportals.classic.client.render.PortalMeshCache.SectionUpdate;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.geom.FramelessShape;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.LoadPlanner;
import dev.immersiveportals.classic.core.plan.PortalSource;
import dev.immersiveportals.classic.core.plan.ViewPlanner;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.editor.EditorHud;
import dev.immersiveportals.classic.travel.PortalCollision;

public class PortalRenderer implements AutoCloseable {

    private static final long ERROR_INTERVAL = 10_000_000_000L;
    private static final int RELEASE_AFTER_FRAMES = 180;

    private static PortalRenderer installed;
    private static float currentPartialTicks;
    private final PortalTerrainPass terrainPass;
    private final PortalShaderView shaderView;
    private boolean isolateLocal;
    private final PortalSource portals;
    private final PortalViewTransition transition = new PortalViewTransition();
    private final PortalSurface bounds = new PortalSurface();
    private Frame frame;
    private ShadowActors shadowActors;
    private boolean terrainStageSeen;

    private record Frame(PortalCamera camera, ViewPlanner.Plan plan, boolean crossing, List<PortalActorClip> cuts,
        PortalSnapshot awaiting) {}

    private record ShadowActors(PortalCamera camera, float partial, List<PortalActorClip> cuts, boolean playerOnly,
        boolean spectator) {}

    private final PortalTerrain terrain;
    private final PortalMeshCache meshes;
    private final PortalOcclusion occlusion = new PortalOcclusion();
    private final PortalBorder border = new PortalBorder();
    private final PortalDisturbance disturbance = new PortalDisturbance();
    private final PortalSurface cameraMask = new PortalSurface();
    private final PortalTranslucency.Scratch sort = new PortalTranslucency.Scratch();
    private final List<Layer> layers = new ArrayList<>();
    private final List<PortalSurface> nestedSurfaces = new ArrayList<>();
    private final List<PortalShaderView.View> branch = new ArrayList<>();
    private final FloatBuffer scratch = BufferUtils.createFloatBuffer(16);
    private final IntBuffer viewport = BufferUtils.createIntBuffer(16);
    private WorldClient world;
    private int idleFrames;
    private int viewsLastFrame;
    private int glassGroups;
    private long nextError;
    private boolean rendering;
    private boolean releaseShadersPending;
    private boolean adaptive;

    private static class Layer implements AutoCloseable {

        private final PortalSurface surface = new PortalSurface();
        private final PortalTarget target = new PortalTarget();
        private final PortalLightmap lightmap = new PortalLightmap();

        @Override
        public void close() {
            target.close();
            lightmap.close();
        }
    }

    public PortalRenderer(PortalSource portals, PortalTerrain terrain) {
        this.portals = portals;
        this.terrain = terrain;
        this.shaderView = new PortalShaderView(terrain.distant());
        this.meshes = new PortalMeshCache(terrain);
        this.terrainPass = new PortalTerrainPass(meshes, terrain, sort);
    }

    public static PortalRenderer install(PortalSource source, PortalTerrain terrain) {
        installed = new PortalRenderer(source, terrain);
        return installed;
    }

    public static SectionUpdate sectionUpdate(Chunk chunk, int sections, int extra) {
        var renderer = installed;
        return renderer == null ? null : renderer.meshes.sectionUpdate(chunk, sections, extra);
    }

    public static void lightChanged(int x, int y, int z) {
        var renderer = installed;
        if (renderer == null || y < 0 || y > 15) return;
        var client = Minecraft.getMinecraft();
        var world = client.theWorld;
        if (world == null) return;
        if (client.func_152345_ab()) renderer.meshes.lightChanged(world, x, y, z);
        else client.func_152344_a(
            () -> {
                if (installed == renderer && client.theWorld == world) renderer.meshes.lightChanged(world, x, y, z);
            });
    }

    public static void approach(PortalFace face, Vec3D eye) {
        if (installed == null) return;
        installed.meshes.approach(face, eye);
        if (face != null && !face.portal()
            .dimension()
            .equals(
                face.portal()
                    .targetDimension())
            && Mods.roxyTerrain()
            && Mods.angelicaRenderer()) installed.shaderView.prepareTerrain(face.portal());
    }

    public static void disconnect() {
        PortalTextureInputs.clear();
        if (installed != null) installed.close();
    }

    /**
     * A pack may reuse its identity after reload. Release old textures only after the nested passes end.
     */
    public static void invalidateShaders() {
        PortalTextureInputs.clear();
        var renderer = installed;
        if (renderer == null) return;
        if (renderer.rendering) renderer.releaseShadersPending = true;
        else renderer.releaseShaders();
    }

    private void releaseShaders() {
        rendering = true;
        try {
            frame = null;
            terrainStageSeen = false;
            isolateLocal = false;
            viewsLastFrame = 0;
            PortalShaderView.cancelTransfer();
            try {
                for (var layer : layers) layer.lightmap.close();
                shaderView.close();
            } finally {
                terrainPass.close();
            }
        } catch (RuntimeException | LinkageError failure) {
            report(failure);
        } finally {
            releaseShadersPending = false;
            rendering = false;
        }
    }

    private void finishRendering() {
        rendering = false;
        if (releaseShadersPending) releaseShaders();
    }

    public static void beforeTerrain(int pass, float partialTicks) {
        if (installed != null) installed.terrainStage(pass, partialTicks, true);
    }

    public static void translucentTerrain() {
        if (installed != null && installed.terrainPass.hasTranslucent()) {
            installed.terrainStage(1, 0, false);
        }
    }

    public static void afterTerrain(int pass, float partialTicks) {
        if (pass == 1) translucentTerrain();
        if (installed != null && pass == 0 && (PortalHandoff.terrainPending() || installed.meshes.hasLiveEdges()))
            installed.terrainStage(pass, partialTicks, false);
    }

    public static boolean canPresentArrival(UUID face, int target) {
        var renderer = installed;
        var client = Minecraft.getMinecraft();
        if (renderer == null || !PortalConfig.renderPortals
            || client.gameSettings.anaglyph
            || client.skipRenderWorld
            || client.currentScreen != null
            || client.renderViewEntity != client.thePlayer
            || !renderer.canDrawTerrain(client)
            || PortalCompatibility.handDepth() >= 0) return false;
        var point = PortalHandoff.destinationPoint(target);
        return point != null && client.thePlayer != null
            && renderer.meshes.prepared(face, target, point, client.thePlayer.width);
    }

    public static void afterDistantTerrain() {
        var renderer = installed;
        if (renderer == null || !renderer.terrainPass.hasDistant()) return;
        var client = Minecraft.getMinecraft();
        if (!renderer.canDrawTerrain(client) || client.theWorld != renderer.world || PortalShaderView.rendering())
            return;
        renderer.rendering = true;
        try {
            renderer.terrainPass.afterDistant(client);
        } catch (RuntimeException | LinkageError failure) {
            renderer.terrainPass.failed(failure);
            renderer.report(failure);
        } finally {
            renderer.finishRendering();
        }
    }

    private boolean canDrawTerrain(Minecraft client) {
        return !rendering && client.theWorld != null
            && client.thePlayer != null
            && client.renderViewEntity != null
            && GLCaps.fboSupported()
            && !PortalCompatibility.renderingShadows();
    }

    private void terrainStage(int pass, float partialTicks, boolean before) {
        Minecraft client = Minecraft.getMinecraft();
        if (!canDrawTerrain(client)) return;
        rendering = true;
        try {
            useWorld(client.theWorld);
            if (pass == 0 && before) {
                shadowActors = null;
                terrainStageSeen = true;
                frame = plan(client, partialTicks);
                terrainPass.reset();
                isolateLocal = frame != null && !frame.plan()
                    .roots()
                    .isEmpty()
                    && (frame.crossing() && client.gameSettings.thirdPersonView != 0 || shaderView.isolateLocal());
                if (frame != null)
                    terrainPass.begin(client, frame.camera(), frame.plan(), frame.crossing(), isolateLocal);
            } else if (pass == 0) {
                terrainPass.arrival(client, partialTicks);
            } else if (pass == 1 && before) {
                if (frame != null && !frame.crossing()) {
                    terrainPass.foreground(client, frame.camera(), frame.plan(), partialTicks);
                }
                terrainPass.compose(client, partialTicks);
            } else if (pass == 1) {
                terrainPass.translucent(client);
            }
        } catch (RuntimeException | LinkageError failure) {
            terrainPass.failed(failure);
            report(failure);
        } finally {
            finishRendering();
        }
    }

    private record Window(PortalCamera camera, float left, float bottom, float right, float top) {

        private Window narrow(PortalSurface bounds, PortalSnapshot portal) {
            if (portal.curved() || portal.shape() instanceof FramelessShape shape && !shape.mounted()) return this;
            bounds.projectBounds(camera, portal);
            return new Window(
                camera,
                Math.max(left, bounds.left()),
                Math.max(bottom, bounds.bottom()),
                Math.min(right, bounds.right()),
                Math.min(top, bounds.top()));
        }
    }

    private class Coverage {

        private final Window screen;
        private final boolean crossing;
        private final IdentityHashMap<ViewPlanner.Node, Window> windows = new IdentityHashMap<>();

        private Coverage(PortalCamera camera, boolean crossing) {
            screen = new Window(camera, -1, -1, 1, 1);
            this.crossing = crossing;
        }

        private Window through(ViewPlanner.Node node) {
            var parent = node.parent() == null ? screen : windows.get(node.parent());
            boolean transit = crossing && node.parent() == null;
            var portal = node.portal();
            var camera = parent.camera()
                .through(portal, !transit);
            var region = transit ? parent : parent.narrow(bounds, portal);
            return new Window(camera, region.left(), region.bottom(), region.right(), region.top());
        }

        private double visible(ViewPlanner.Node parent, PortalSnapshot portal) {
            var window = parent == null ? screen : windows.computeIfAbsent(parent, this::through);
            if (window.camera() == null || parent != null && !window.camera()
                .intersects(portal.bounds())) return 0;
            var visible = window.narrow(bounds, portal);
            return Math.max(0, visible.right() - visible.left()) * Math.max(0, visible.top() - visible.bottom());
        }
    }

    private Frame plan(Minecraft mc, float partialTicks) {
        currentPartialTicks = partialTicks;
        var viewer = mc.renderViewEntity;
        double reach = PortalConfig.viewDistance;
        String dimension = Integer.toString(world.provider.dimensionId);
        double radius = reach + 16;
        var center = new Vec3D(viewer.posX, viewer.posY, viewer.posZ);
        var nearby = portals.portalsIn(dimension, Box3D.around(center, radius, radius, radius));
        var cameraExit = PortalCameraExit.face(mc);
        if (nearby.isEmpty() && cameraExit == null) {
            SceneEffects.observe(ViewPlanner.Plan.EMPTY);
            transition.reset();
            return null;
        }
        FramelessSurface.begin(mc, partialTicks);
        var camera = PortalCamera.capture(viewer, partialTicks, scratch);
        camera = transition.anchor(mc, camera, nearby, partialTicks);
        var crossing = transition.sample(mc, camera, nearby, partialTicks);
        if (cameraExit != null) crossing = PortalCameraExit
            .select(mc, PortalViewTransition.pivot(mc, partialTicks), camera.eye(), crossing);
        var settings = new ViewPlanner.Settings(
            PortalConfig.renderPortals ? PortalConfig.maxDepth : 1,
            PortalConfig.maxViews,
            reach,
            reach,
            0.02,
            0.0002);
        if (crossing != null) camera = transition.destinationCamera(mc, camera, crossing);
        var coverage = new Coverage(camera, crossing != null);
        var plan = crossing == null
            ? ViewPlanner
                .plan(dimension, camera.eye(), camera::intersects, portals, settings, portal -> true, coverage::visible)
            : ViewPlanner.crossing(crossing, camera.eye(), portals, settings, coverage::visible);
        SceneEffects.observe(plan);
        PortalSnapshot awaiting = null;
        List<PortalActorClip> cuts = List.of();
        if (crossing == null && !plan.roots()
            .isEmpty() && actorClipping(mc)) {
            cuts = new ArrayList<>();
            for (var node : plan.roots()) {
                var portal = node.portal();
                if (!PortalActorClip.enabled(portal) || exit(mc, camera, node) == null) continue;
                var cut = new PortalActorClip(portal, false, camera.eye(), partialTicks);
                if (transition.awaitingCrossing(portal)) {
                    awaiting = portal;
                    cuts.add(0, cut);
                } else cuts.add(cut);
            }
        }
        return new Frame(camera, plan, crossing != null, cuts, awaiting);
    }

    private static boolean actorClipping(Minecraft client) {
        return PortalConfig.renderPortals && PortalConfig.renderEntities && !client.gameSettings.anaglyph;
    }

    public static boolean awaitingCrossing(PortalSnapshot portal) {
        var renderer = installed;
        var awaiting = renderer == null || renderer.frame == null ? null : renderer.frame.awaiting();
        return awaiting != null && (portal == null || portal == awaiting);
    }

    protected static boolean crossingView() {
        var renderer = installed;
        return renderer != null && renderer.frame != null && renderer.frame.crossing();
    }

    protected static boolean cameraForeground(Minecraft client) {
        return client.gameSettings.thirdPersonView != 0 && crossingView()
            && RenderViews.depth() == 1
            && !PortalShaderView.rendering();
    }

    protected static void blendForeground() {
        OpenGlHelper
            .glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
    }

    protected static boolean headCrossed(PortalSnapshot portal, Vec3D head, int view) {
        return installed != null && installed.transition.headCrossed(portal, head, view);
    }

    /**
     * Called before the original renderer applies a model pose. GUI and nested world draws have separate scopes.
     */
    public static PortalCurveClip nativeBody(Entity entity, ActorMotion.Sample sample) {
        var renderer = installed;
        if (renderer == null || renderer.rendering) return null;
        var shadows = renderer.shadowActors;
        var frame = renderer.frame;
        if (shadows == null && (frame == null || frame.cuts()
            .isEmpty() || MinecraftForgeClient.getRenderPass() < 0)) return null;
        if (entity.worldObj != Minecraft.getMinecraft().theWorld || PortalCurveClip.active()
            || !PortalActorSlice.renderable(entity)) return null;
        try {
            for (var cut : shadows == null ? frame.cuts() : shadows.cuts()) {
                var clip = cut.nativeBody(entity, sample);
                if (clip == null) continue;
                if (shadows != null) {
                    try {
                        PortalCompatibility.skipActorReplay();
                    } catch (RuntimeException | LinkageError failure) {
                        clip.close();
                        throw failure;
                    }
                }
                return clip;
            }
        } catch (RuntimeException | LinkageError failure) {
            renderer.report(failure);
        }
        return null;
    }

    /**
     * The primary shadow map is built before sortAndRender prepares the main camera's color plan.
     */
    public static void beginActorShadows(Frustrum frustum, double x, double y, double z, float partial,
        boolean playerOnly, boolean spectator) {
        var renderer = installed;
        if (renderer == null || renderer.rendering || !PortalConfig.portalShadows || playerOnly && spectator) return;
        var mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || mc.renderViewEntity == null || !actorClipping(mc)) return;
        try {
            var origin = new Vec3D(x, y, z);
            double radius = PortalConfig.viewDistance;
            var nearby = renderer.portals.portalsIn(
                Integer.toString(mc.theWorld.provider.dimensionId),
                Box3D.around(origin, radius, radius, radius));
            if (nearby.isEmpty()) return;
            var cuts = new ArrayList<PortalActorClip>();
            for (var portal : nearby) {
                if (!PortalActorClip.enabled(portal) || !portal.faces(origin, 0) || portal.distanceTo(origin) > radius)
                    continue;
                var bounds = portal.bounds()
                    .inflate(2);
                if (!frustum.isBoundingBoxInFrustum(
                    AxisAlignedBB.getBoundingBox(
                        bounds.minX(),
                        bounds.minY(),
                        bounds.minZ(),
                        bounds.maxX(),
                        bounds.maxY(),
                        bounds.maxZ())))
                    continue;
                cuts.add(new PortalActorClip(portal, false, origin, partial));
                if (cuts.size() >= PortalConfig.maxViews) break;
            }
            if (cuts.isEmpty()) return;
            var manager = RenderManager.instance;
            var camera = PortalCamera.shadow(origin, manager.playerViewY, manager.playerViewX);
            renderer.shadowActors = new ShadowActors(camera, partial, cuts, playerOnly, spectator);
        } catch (RuntimeException | LinkageError failure) {
            renderer.report(failure);
        }
    }

    /**
     * Native model batches have drained, and the original shadow viewport and entity bias are still active.
     */
    public static void finishActorShadows() {
        var renderer = installed;
        if (renderer == null || renderer.shadowActors == null) return;
        var shadows = renderer.shadowActors;
        renderer.shadowActors = null;
        renderer.rendering = true;
        try {
            var mc = Minecraft.getMinecraft();
            for (var cut : shadows.cuts()) {
                var batch = PortalActors
                    .foregroundShadow(mc, renderer.terrain, cut.portal(), shadows.camera(), shadows.partial());
                if (batch != null) batch.shadowEntities(shadows.playerOnly(), shadows.spectator(), null);
            }
        } catch (RuntimeException | LinkageError failure) {
            renderer.report(failure);
        } finally {
            renderer.finishRendering();
        }
    }

    private void useWorld(WorldClient current) {
        if (current == world) return;
        frame = null;
        terrainStageSeen = false;
        transition.reset();
        if (world != null) {
            if (PortalHandoff.pending()) meshes.detachWorld();
            else close();
        }
        world = current;
    }

    public static float partialTicks() {
        return currentPartialTicks;
    }

    public static boolean isRenderingPortalView() {
        return RenderViews.isRenderingPortalView();
    }

    public static PortalSnapshot currentView() {
        ViewInfo current = RenderViews.current();
        return current == null ? null : current.portal();
    }

    public static PortalMeshCache.Statistics statistics() {
        return installed == null ? PortalMeshCache.Statistics.EMPTY : installed.meshes.statistics();
    }

    public static int activeViews() {
        return installed == null ? 0 : installed.viewsLastFrame;
    }

    public int viewsLastFrame() {
        return viewsLastFrame;
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public void overlay(RenderBlockOverlayEvent event) {
        if (event.overlayType != RenderBlockOverlayEvent.OverlayType.BLOCK || !PortalConfig.seamlessTravel
            || !PortalConfig.renderPortals) return;
        var client = Minecraft.getMinecraft();
        if (client.thePlayer == event.player && client.renderViewEntity == event.player
            && client.gameSettings.thirdPersonView == 0
            && (transition.insideBacking(client, event.renderPartialTicks) || PortalCollision.behindEyes(event.player)))
            event.setCanceled(true);
    }

    @SubscribeEvent(priority = EventPriority.HIGH)
    public void render(RenderWorldLastEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        EntityLivingBase viewer = mc.renderViewEntity;
        if (rendering || viewer == null
            || mc.theWorld == null
            || mc.thePlayer == null
            || !GLCaps.fboSupported()
            || PortalCompatibility.renderingShadows()) {
            return;
        }
        rendering = true;
        viewsLastFrame = terrainPass.count();
        try {
            useWorld(mc.theWorld);
            occlusion.nextFrame();
            if (frame == null && !terrainStageSeen) frame = plan(mc, event.partialTicks);
            var active = frame;
            if (active == null || active.plan()
                .roots()
                .isEmpty()) {
                boolean preparing = !mc.gameSettings.anaglyph && PortalHandoff.pendingFace() == null
                    && meshes.prepareOffscreen(world);
                if (preparing || PortalHandoff.terrainPending()) {
                    idleFrames = 0;
                    shaderView.idleFrame();
                } else idle();
                return;
            }
            var plan = active.plan();
            glassGroups = Mods.PowerToolClassic.isModLoaded() ? PowerToolOutlines.selected(mc.thePlayer) : 0;
            terrainPass.overlays(mc);
            var camera = active.camera();
            long deadline = System.nanoTime() + (long) (PortalConfig.renderBudgetMs * 1_000_000);
            idleFrames = 0;
            if (viewsLastFrame > 0 && plan.roots()
                .stream()
                .allMatch(
                    node -> terrainPass.composed(
                        node.portal()
                            .id()))) {
                if (!active.crossing() || meshes.preparingThirdPerson()) meshes.prepareOffscreen(world);
                shaderView.idleFrame();
                finishingEffects(mc, active, event.partialTicks);
                return;
            }
            adaptive = PortalConfig.adaptiveResolution && plan.viewCount() > 1;
            viewport.clear();
            GL11.glGetInteger(GL11.GL_VIEWPORT, viewport);
            if (viewport.get(2) <= 0 || viewport.get(3) <= 0) {
                return;
            }
            try (PortalRenderState state = new PortalRenderState()) {
                meshes.beginFrame(world, deadline);
                try {
                    shaderView.beginFrame(mc, plan.viewCount());
                    // Draw the preferred root first. If it is occluded or missing data the next root can still use
                    // Iris.
                    var preferred = shaderView.preferred(mc, camera, plan.roots());
                    if (preferred != null) draw(mc, camera, preferred, state.framebuffer(), event.partialTicks);
                    for (ViewPlanner.Node root : plan.roots()) {
                        if (root != preferred && !terrainPass.composed(
                            root.portal()
                                .id()))
                            draw(mc, camera, root, state.framebuffer(), event.partialTicks);
                    }
                    if (!active.crossing() || meshes.preparingThirdPerson()) meshes.prepareReturn();
                } finally {
                    shaderView.endFrame();
                    meshes.endFrame();
                }
            }
            finishingEffects(mc, active, event.partialTicks);
        } catch (RuntimeException | LinkageError failure) {
            report(failure);
        } finally {
            glassGroups = 0;
            frame = null;
            terrainStageSeen = false;
            finishRendering();
        }
    }

    private void finishingEffects(Minecraft client, Frame active, float partialTicks) {
        var roots = active.plan()
            .roots();
        border.draw(client.renderViewEntity, active.camera(), roots, partialTicks);
        if (!active.crossing() && PortalConfig.renderPortals && !client.gameSettings.anaglyph)
            disturbance.draw(client, active.camera(), roots, partialTicks);
    }

    private Layer layer(int depth) {
        while (layers.size() < depth) layers.add(new Layer());
        return layers.get(depth - 1);
    }

    private record Exit(int dimension, Vec3D focus, int radius) {}

    private Exit exit(Minecraft mc, PortalCamera parent, ViewPlanner.Node node) {
        var portal = node.portal();
        int dimension = Integer.parseInt(portal.targetDimension());
        // Match the server's streaming focus for wide, offset and scaled shapes.
        Vec3D focus = LoadPlanner.streamingFocus(portal, node.eyeInTarget());
        int x = (int) Math.floor(focus.x()) >> 4;
        int z = (int) Math.floor(focus.z()) >> 4;
        boolean live = dimension == world.provider.dimensionId && !world.getChunkFromChunkCoords(x, z)
            .isEmpty();
        if (!live && !terrain.hasColumn(dimension, x, z)
            && !meshes.hasReturn(portal)
            && PortalCameraExit.sky(portal) == null) return null;
        return new Exit(dimension, focus, radius(mc, node, parent.eye()));
    }

    private void draw(Minecraft mc, PortalCamera parent, ViewPlanner.Node node, int parentTarget, float partialTicks) {
        if (releaseShadersPending) return;
        PortalSnapshot portal = node.portal();
        boolean crossing = frame != null && frame.crossing() && node.depth() == 1;
        if (!crossing && !parent.intersects(portal.bounds())) {
            return;
        }
        Layer layer = layer(node.depth());
        boolean cameraCrossing = crossing && mc.gameSettings.thirdPersonView != 0 && PortalConfig.renderPortals;
        if (cameraCrossing) {
            layer.surface.coverViewport();
        } else if (node.depth() == 1) {
            if (!layer.surface.projectComposite(mc, parent, portal, crossing)) return;
        } else {
            if (!layer.surface.project(parent, portal)) return;
            double pixels = (layer.surface.right() - layer.surface.left()) * viewport.get(2)
                * (layer.surface.top() - layer.surface.bottom())
                * viewport.get(3)
                * .25;
            if (pixels < 1) return;
        }
        if (!crossing && node.depth() == 1
            && PortalConfig.renderPortals
            && !mc.gameSettings.anaglyph
            && !awaitingCrossing(portal)
            && !occlusion.visible(parent, portal, layer.surface)) {
            return;
        }
        if (!PortalConfig.renderPortals) {
            parent.apply(scratch);
            layer.surface.drawFallback(mc, portal, parent.eye(), true);
            return;
        }
        var destination = exit(mc, parent, node);
        if (destination == null) return;
        int dimension = destination.dimension();
        PortalCamera camera = parent.through(portal, !crossing);
        if (camera == null) {
            return;
        }
        int shift = node.depth() - 1;
        double scale = Math.max(0.25, Math.min(1, PortalConfig.portalResolution));
        int targetWidth = Math.max(1, (int) Math.round(viewport.get(2) * scale) >> shift);
        int targetHeight = Math.max(1, (int) Math.round(viewport.get(3) * scale) >> shift);
        // Keep one allocation per depth even when siblings have different quality levels.
        int reduction = adaptive && node.quality() != ViewPlanner.Quality.FULL ? 1 : 0;
        int width = Math.max(1, targetWidth >> reduction);
        int height = Math.max(1, targetHeight >> reduction);
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        RenderViews.enter(
            new ViewInfo(
                node.depth(),
                portal,
                portal.targetDimension(),
                camera.eye(),
                reduction > 0 || shift > 0 || scale < 1));
        int texture = 0;
        List<PortalSectionMesh> submitted = null;
        try {
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            // A local entrance with a remote child cannot use the main world's deferred terrain pass.
            boolean isolated = node.depth() == 1
                && (dimension != world.provider.dimensionId || isolateLocal
                    || !node.children()
                        .isEmpty())
                && shaderView.available(mc);
            var opening = isolated && !node.children()
                .isEmpty() ? new PortalStencil.Opening(layer.surface, null, portal, parent.eye()) : null;
            var view = prepare(
                mc,
                node,
                destination,
                camera,
                isolated ? targetWidth : width,
                isolated ? targetHeight : height,
                partialTicks,
                crossing,
                opening,
                null,
                isolated);
            camera = view.camera();
            submitted = view.meshes();
            if (cameraCrossing) cameraMask.projectCamera(parent, camera, portal);
            if (isolated) {
                try {
                    branch.add(view);
                    collectChildren(mc, view);
                    texture = shaderView.draw(mc, branch, cameraCrossing ? cameraMask : null);
                    if (texture != 0) viewsLastFrame += branch.size() - 1;
                } finally {
                    branch.clear();
                }
            }
            if (texture == 0) {
                layer.target.bind(targetWidth, targetHeight);
                if (reduction > 0) GL11.glViewport(0, 0, width, height);
                layer.surface.scissor(width, height);
                view.environment()
                    .clear(mc, camera, scratch);
                drawPass(mc, view, 0);
                for (ViewPlanner.Node child : node.children()) {
                    draw(mc, camera, child, layer.target.framebuffer(), partialTicks);
                }
                if (cameraCrossing) cameraMask.maskCamera();
                drawPass(mc, view, 1);
                if (!crossing) PortalTargeting.drawOutline(node, camera.eye());
                renderOverlays(mc, node, camera, dimension, view.partialTicks(), false, view.meshes(), crossing);
                texture = layer.target.texture();
            }
        } catch (RuntimeException | LinkageError failure) {
            report(failure);
        } finally {
            RenderViews.exit();
            FBO.glBindFramebuffer(GL30.GL_FRAMEBUFFER, parentTarget);
            GL11.glPopAttrib();
        }
        if (texture != 0) {
            boolean reduced = texture == layer.target.texture();
            float u = reduced ? (float) width / targetWidth : 1;
            float v = reduced ? (float) height / targetHeight : 1;
            if (cameraCrossing) layer.surface.compositeCamera(texture, u, v);
            else layer.surface.composite(texture, u, v);
            if (node.depth() == 1) meshes.presented(portal.id(), submitted);
            viewsLastFrame++;
        }
    }

    private PortalShaderView.View prepare(Minecraft mc, ViewPlanner.Node node, Exit destination, PortalCamera camera,
        int width, int height, float partialTicks, boolean crossing, PortalStencil.Opening opening,
        PortalShaderView.View parent, boolean isolated) {
        int dimension = destination.dimension();
        var exit = destination.focus();
        int radius = destination.radius();
        var environment = new PortalEnvironment(
            world,
            terrain,
            dimension,
            crossing ? camera.eye() : exit,
            camera,
            radius,
            partialTicks,
            node.portal());
        /*
         * Children sharing the root depth buffer inherit its lens and accumulate only their own scales.
         */
        if (parent == null) camera = camera.forPortalView(environment.fogEnd(), isolated);
        String name = !isolated ? ""
            : dimension == world.provider.dimensionId ? world.provider.getDimensionName()
                : terrain.dimensionName(dimension);
        List<PortalSectionMesh> visible;
        List<PortalSectionMesh> shadowMeshes;
        try (var ignored = isolated ? shaderView.lighting(dimension, name, parent != null) : null) {
            visible = meshes.visible(dimension, exit, camera, node.cone(), radius, node.portal(), crossing);
            boolean shadows = isolated && shaderView.castsTerrainShadows(dimension);
            shadowMeshes = shadows ? meshes.shadowCasters(dimension, exit, radius, visible) : null;
        }
        var actors = PortalConfig.renderEntities && node.depth() <= 2 ? new PortalActors(
            mc,
            terrain,
            node.portal(),
            camera,
            node.cone(),
            dimension,
            exit,
            radius,
            visible,
            shadowMeshes,
            partialTicks) : null;
        return new PortalShaderView.View(
            node,
            camera,
            environment,
            layer(node.depth()).lightmap,
            visible,
            shadowMeshes == null ? visible : shadowMeshes,
            sort,
            actors,
            dimension,
            name,
            width,
            height,
            partialTicks,
            crossing,
            opening,
            parent);
    }

    /**
     * Retain one projected surface per descendant until both deferred passes finish, including siblings.
     */
    private void collectChildren(Minecraft mc, PortalShaderView.View parent) {
        var observer = parent.camera();
        for (var node : parent.node()
            .children()) {
            var portal = node.portal();
            if (!observer.intersects(portal.bounds())) continue;
            int index = branch.size() - 1;
            if (index == nestedSurfaces.size()) nestedSurfaces.add(new PortalSurface());
            var surface = nestedSurfaces.get(index);
            if (!surface.project(observer, portal, true)) continue;
            var destination = exit(mc, observer, node);
            if (destination == null) continue;
            var camera = observer.through(portal);
            if (camera == null) continue;
            var opening = new PortalStencil.Opening(
                surface,
                parent.opening()
                    .surface(),
                portal,
                observer.eye());
            RenderViews.enter(new ViewInfo(node.depth(), portal, portal.targetDimension(), camera.eye(), false));
            try {
                var child = prepare(
                    mc,
                    node,
                    destination,
                    camera,
                    parent.width(),
                    parent.height(),
                    parent.partialTicks(),
                    false,
                    opening,
                    parent,
                    true);
                branch.add(child);
                collectChildren(mc, child);
            } finally {
                RenderViews.exit();
            }
        }
    }

    public static int radius(Minecraft client, ViewPlanner.Node node, Vec3D eye) {
        int distance = Math.max(1, client.gameSettings.renderDistanceChunks);
        int cap = Math.min(distance, PortalConfig.remoteRadius);
        // Portal discovery range limits which entrances qualify, independently of the direct exit's view radius.
        if (node.depth() == 1) return cap;
        cap = Math.min(cap, 3);
        double approach = node.portal()
            .distanceTo(eye);
        double reach = (PortalConfig.viewDistance - approach) * node.portal()
            .warp()
            .scale();
        return Math.max(1, Math.min(cap, (int) Math.ceil(reach / 16)));
    }

    protected static boolean glassActive() {
        return installed != null && installed.glassGroups != 0;
    }

    private void drawGlass(Minecraft client, ViewPlanner.Node node, PortalCamera camera, int dimension,
        List<PortalSectionMesh> visible) {
        var local = client.theWorld.provider.dimensionId == dimension ? client.theWorld : null;
        var remote = terrain.blocks(dimension) instanceof World snapshot ? snapshot : null;
        int radius = MathHelper.clamp_int(client.gameSettings.renderDistanceChunks, 2, 16) * 16;
        PowerToolOutlines
            .draw(visible, glassGroups, local, remote, camera, node.cone(), radius, cameraForeground(client));
    }

    public static void renderOverlays(Minecraft mc, ViewPlanner.Node node, PortalCamera camera, int dimension,
        float partialTicks, boolean deferred) {
        renderOverlays(mc, node, camera, dimension, partialTicks, deferred, List.of(), false);
    }

    protected static void renderOverlays(Minecraft mc, ViewPlanner.Node node, PortalCamera camera, int dimension,
        float partialTicks, boolean deferred, List<PortalSectionMesh> visible, boolean crossing) {
        var renderer = installed;
        if (renderer == null || mc.thePlayer == null) return;
        boolean glass = renderer.glassGroups != 0 && !visible.isEmpty();
        boolean guides = !crossing && (FormationEffects.visible() || PortalConfig.editorPreview
            || !node.children()
                .isEmpty());
        if (!glass && !guides) return;
        try {
            // Rim depth uses normalized projected rays. Geometry and previews require the parent's world matrix.
            if (!crossing && !node.children()
                .isEmpty())
                renderer.border.drawInView(mc.renderViewEntity, camera, node.children(), partialTicks, deferred);
            try (var clip = crossing ? null : PortalCurveClip.enter(node.portal(), camera.eye(), false)) {
                if (glass) renderer.drawGlass(mc, node, camera, dimension, visible);
                if (!guides) return;
                if (FormationEffects.visible()) FormationEffects.draw(mc, partialTicks, camera.eye(), dimension, true);
                DoorControls.renderThrough(mc, partialTicks, camera.eye(), dimension);
                EditorHud.renderThrough(mc, partialTicks, camera.eye(), dimension);
            }
        } catch (RuntimeException | LinkageError failure) {
            renderer.report(failure);
        }
    }

    private void drawPass(Minecraft mc, PortalShaderView.View view, int pass) {
        var camera = view.camera();
        camera.apply(scratch);
        view.environment()
            .applyFog(scratch);
        try (var clip = view.crossing() ? null
            : PortalCurveClip.enter(
                view.node()
                    .portal(),
                camera.eye(),
                false)) {
            drawGeometry(mc, view, pass);
        }
    }

    private void drawGeometry(Minecraft mc, PortalShaderView.View view, int pass) {
        var camera = view.camera();
        var visible = view.meshes();
        view.lightmap()
            .bind(mc, view.dimension(), view.environment(), view.partialTicks());
        mc.getTextureManager()
            .bindTexture(TextureMap.locationBlocksTexture);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_DEPTH_TEST);
        GL11.glEnable(GL11.GL_CULL_FACE);
        GL11.glCullFace(GL11.GL_BACK);
        GL11.glDepthFunc(GL11.GL_LEQUAL);
        GL11.glDepthMask(pass == 0);
        GL11.glDisable(GL11.GL_LIGHTING);
        GL11.glEnable(GL11.GL_ALPHA_TEST);
        GL11.glAlphaFunc(GL11.GL_GREATER, 0.1f);
        GL11.glShadeModel(GL11.GL_SMOOTH);
        GL11.glColor4f(1, 1, 1, 1);
        if (pass == 0) {
            GL11.glDisable(GL11.GL_BLEND);
            PortalMeshCache.drawViewOpaque(visible, camera.eye());
        } else {
            GL11.glEnable(GL11.GL_BLEND);
            if (view.crossing() && mc.gameSettings.thirdPersonView != 0) blendForeground();
            else OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
            PortalSectionMesh.drawTranslucent(visible, camera.eye(), sort);
        }
        if (view.actors() != null) view.actors()
            .draw(pass);
        if (pass == 1) {
            var weather = view.environment()
                .weather();
            if (weather != null) weather.draw(mc, view.partialTicks(), false);
            PortalBlockEffects.draw(mc, camera, view.dimension(), view.partialTicks());
        }
    }

    private void report(Throwable failure) {
        long now = System.nanoTime();
        if (nextError == 0 || now - nextError >= 0) {
            nextError = now + ERROR_INTERVAL;
            ImmersivePortals.LOG.error("Unable to draw a portal view", failure);
        }
    }

    private void idle() {
        shaderView.idleFrame();
        if (idleFrames == RELEASE_AFTER_FRAMES && meshes.hasLiveEdges()) return;
        if (++idleFrames >= RELEASE_AFTER_FRAMES) {
            release(true);
            if (meshes.hasLiveEdges()) idleFrames = RELEASE_AFTER_FRAMES;
        }
    }

    @SubscribeEvent
    public void onWorldUnload(WorldEvent.Unload event) {
        if (event.world == world) {
            if (PortalHandoff.pending()) {
                meshes.detachWorld();
                shaderView.transfer(world.provider.dimensionId);
                terrainPass.reset();
                world = null;
            } else close();
        }
    }

    @SubscribeEvent
    public void onTextureStitch(TextureStitchEvent.Post event) {
        if (event.map.getTextureType() == 0) {
            VortexProgram.release();
            border.close();
            if (rendering) releaseShadersPending = true;
            else releaseShaders();
            meshes.close();
        }
    }

    @Override
    public void close() {
        release(false);
    }

    private void release(boolean idle) {
        transition.reset();
        frame = null;
        shadowActors = null;
        terrainStageSeen = false;
        terrainPass.close();
        if (idle) shaderView.releaseIdle();
        else shaderView.close();
        PortalLegacyCurve.release();
        border.close();
        disturbance.close();
        if (!idle) VortexProgram.release();
        FramelessSurface.clear();
        if (idle) meshes.idle();
        else meshes.close();
        occlusion.close();
        sort.clear();
        layers.forEach(Layer::close);
        layers.clear();
        nestedSurfaces.clear();
        if (!idle) world = null;
        idleFrames = 0;
    }
}
