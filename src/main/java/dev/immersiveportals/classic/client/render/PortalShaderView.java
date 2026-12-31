package dev.immersiveportals.classic.client.render;

import java.lang.ref.WeakReference;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.coderbot.iris.Iris;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.gl.program.Program;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.coderbot.iris.shaderpack.ShaderPack;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.entity.EntityLivingBase;
import net.minecraftforge.client.MinecraftForgeClient;

import org.joml.Vector3d;
import org.joml.Vector3i;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import com.gtnewhorizons.angelica.compat.mojang.Camera;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.rendering.RenderingState;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.client.RenderViews;
import dev.immersiveportals.classic.api.client.ViewInfo;
import dev.immersiveportals.classic.client.PortalHandoff;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.roxy.RoxyPortalDepth;
import dev.immersiveportals.classic.compat.roxy.RoxyShaderWarmup;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.plan.ViewPlanner;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.mixins.early.AccessorPortalFramebuffer;
import dev.immersiveportals.classic.mixins.early.AccessorPortalPipeline;

public class PortalShaderView implements AutoCloseable {

    private static final boolean TRACE = Boolean.getBoolean("ipclassic.debugTransfer");
    private static Thread drawing;
    private static Framebuffer output;
    private static PortalEnvironment scene;
    private static PortalShaderHistory history;
    private static WeakReference<PortalShaderLayout> primaryOwner = new WeakReference<>(null);
    private static PortalShaderHistory primaryHistory;
    private static PortalShaderView transferring;
    private WeakReference<NetHandlerPlayClient> transferConnection = new WeakReference<>(null);
    private final Focus focus = new Focus();
    private final PortalRemoteLod visibility;
    private final Map<Integer, LightMode> lighting = new HashMap<>();
    private PortalShaderPool pool;
    private int transferSource;
    private boolean unsupported;
    private boolean primaryDrawn;

    public PortalShaderView() {
        this(null);
    }

    public PortalShaderView(PortalRemoteLod visibility) {
        this.visibility = visibility;
    }

    public static boolean rendering() {
        return drawing == Thread.currentThread();
    }

    public static Framebuffer output() {
        return rendering() ? output : null;
    }

    public static PortalEnvironment environment() {
        return rendering() ? scene : null;
    }

    public static PortalShaderHistory history() {
        if (drawing != null) return rendering() ? history : null;
        return primaryHistory != null && Mods.Angelica.isModLoaded() ? firstPrimaryFrame() : null;
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static PortalShaderHistory firstPrimaryFrame() {
        var owner = primaryOwner.get();
        var manager = Iris.getPipelineManager();
        return owner != null && manager != null && manager.getPipelineNullable() == owner ? primaryHistory : null;
    }

    public static void finishPrimary(PortalShaderLayout layout) {
        if (primaryHistory == null || primaryOwner.get() != layout || rendering()) return;
        primaryHistory.transfer();
        primaryHistory = null;
        primaryOwner.clear();
    }

    public interface RendererReload {

        boolean ipclassic$deferReload();
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    public static void completeReload(boolean loaded) {
        var settings = BlockRenderingSettings.INSTANCE;
        if (loaded) settings.clearReloadRequired();
        else settings.reloadRendererIfRequired();
    }

    public interface DepthVersions {

        int ipclassic$viewDepthVersion(int version);
    }

    public record View(ViewPlanner.Node node, PortalCamera camera, PortalEnvironment environment,
        PortalLightmap lightmap, List<PortalSectionMesh> meshes, List<PortalSectionMesh> shadowCasters,
        PortalTranslucency.Scratch sort, PortalActors actors, int dimension, String name, int width, int height,
        float partialTicks, boolean crossing, PortalStencil.Opening opening, View parent) {

        private void enter() {
            enterAfter(null);
        }

        private void enterAfter(View active) {
            if (parent == null || this == active) return;
            parent.enterAfter(active);
            var portal = node.portal();
            RenderViews.enter(new ViewInfo(node.depth(), portal, portal.targetDimension(), camera.eye(), false));
        }

        private void leave() {
            leaveAfter(null);
        }

        private void leaveAfter(View active) {
            if (parent == null || this == active) return;
            RenderViews.exit();
            parent.leaveAfter(active);
        }
    }

    public static class Focus {

        private UUID owner;
        private UUID challenger;
        private long since;

        public void rendered(UUID id) {
            if (owner == null || !owner.equals(id)) challenger = null;
            owner = id;
        }

        public ViewPlanner.Node choose(List<ViewPlanner.Node> roots, String local, Vec3D eye, Vec3D forward, long now) {
            ViewPlanner.Node largest = null, current = null, aimed = null;
            double nearest = Double.POSITIVE_INFINITY;
            for (var node : roots) {
                var portal = node.portal();
                if (local.equals(portal.targetDimension())) continue;
                if (largest == null) largest = node;
                else if (node.priority() < largest.priority() * 0.8) break;
                if (portal.id()
                    .equals(owner)) current = node;
                double distance = rayDistance(portal, eye, forward);
                if (distance > 0 && distance < nearest) {
                    nearest = distance;
                    aimed = node;
                }
            }
            // A fractional camera offset can invert the solid angles of two otherwise equal doors.
            if (aimed == null && current != null && current.priority() >= largest.priority() * 0.95) aimed = current;
            var next = aimed == null ? largest : aimed;
            if (current == null || next == current) {
                challenger = null;
                return next;
            }
            // A momentary pass over a border should not rebuild a dimension pipeline.
            var id = next.portal()
                .id();
            if (!id.equals(challenger)) {
                challenger = id;
                since = now;
            }
            return now - since >= 100_000_000L ? next : current;
        }

        public static double rayDistance(PortalSnapshot portal, Vec3D eye, Vec3D forward) {
            if (!portal.curved()) {
                double hit = portal.plane()
                    .intersectRay(eye, forward);
                return hit > 0 && Double.isFinite(hit) && portal.projectsInside(eye.addScaled(forward, hit)) ? hit
                    : Double.NaN;
            }
            var box = portal.bounds();
            double length = eye.distanceTo(box.center()) + box.halfExtents()
                .length() + 1;
            var end = eye.addScaled(forward, length);
            double hit = portal.crossingFraction(eye, end, 0);
            if (portal.drawsBothSides()) {
                // Reversing the finite ray exposes the other oriented root without rebuilding the aperture.
                double other = 1 - portal.crossingFraction(end, eye, 0);
                if (other > 0 && (!(hit > 0) || other < hit)) hit = other;
            }
            return hit * length;
        }
    }

    private boolean enabled(Minecraft client) {
        return !unsupported && drawing == null
            && PortalConfig.dimensionShaders
            && PortalConfig.shaderPortals
            && !client.gameSettings.anaglyph
            && Mods.Angelica.isModLoaded();
    }

    public boolean available(Minecraft client) {
        if (!enabled(client)) return false;
        return shaderActive();
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean shaderActive() {
        try {
            return Adapter.active();
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    public ViewPlanner.Node preferred(Minecraft client, PortalCamera camera, List<ViewPlanner.Node> roots) {
        if (pool != null) pool.plan(roots, null);
        if (roots.size() < 2 || !available(client)) {
            focus.challenger = null;
            return null;
        }
        return focus.choose(
            roots,
            Integer.toString(client.theWorld.provider.dimensionId),
            camera.eye(),
            camera.forward(),
            System.nanoTime());
    }

    /**
     * Separate the local eye only when the primary shader pack uses real shadow maps.
     */
    public boolean isolateLocal() {
        if (unsupported || !PortalConfig.dimensionShaders
            || !PortalConfig.portalShadows
            || !PortalConfig.shaderPortals
            || !Mods.Angelica.isModLoaded()) return false;
        return isolateShadows();
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private boolean isolateShadows() {
        try {
            return Adapter.localShadows();
        } catch (RuntimeException | LinkageError failure) {
            unsupported = true;
            ImmersivePortals.LOG.warn("Unable to isolate local portal shadows", failure);
            return false;
        }
    }

    private record LightMode(String name, int generation, int flags) {}

    protected PortalCompatibility.Lighting lighting(int dimension, String name, boolean nested) {
        int generation = PortalShaders.materialGeneration();
        if (pool == null || generation < 0 || name == null || name.isEmpty() || !Mods.angelicaRenderer()) return null;
        var known = lighting.get(dimension);
        if (known == null || known.generation() != generation
            || !known.name()
                .equals(name)) {
            if (!pool.mayResolveProgram(dimension, nested)) return null;
            known = new LightMode(name, generation, programLighting(dimension, name));
            lighting.put(dimension, known);
        }
        return known.flags() == PortalCompatibility.bakedLighting() ? null
            : new PortalCompatibility.Lighting(known.flags());
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static int programLighting(int dimension, String name) {
        try {
            var pack = Iris.getCurrentPack()
                .orElse(null);
            var programs = pack == null ? null : PortalShaderProgram.resolve(pack, name, dimension);
            if (programs != null) {
                var directives = programs.getPackDirectives();
                return PortalCompatibility.lightingFlags(directives.shouldUseSeparateAo(), directives.isOldLighting());
            }
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn("Using main terrain lighting for portal dimension {}", dimension, failure);
        }
        return PortalShaders.mainLighting();
    }

    public boolean castsTerrainShadows(int dimension) {
        if (unsupported || pool == null
            || !PortalConfig.portalShadows
            || !PortalConfig.dimensionShaders
            || !PortalConfig.shaderPortals) return false;
        try {
            var active = pool.destination(dimension, null);
            return PortalShadowPass.supported() && (active == null || active.shadowSize() > 0);
        } catch (LinkageError failure) {
            return false;
        }
    }

    public void beginFrame(Minecraft client, int views) {
        finishUnclaimed(client);
        primaryDrawn = false;
        if (!available(client)) {
            if (pool != null) closeAdapter();
            return;
        }
        try {
            if (pool == null) pool = new PortalShaderPool(visibility);
            pool.begin(System.nanoTime(), views);
        } catch (RuntimeException | LinkageError failure) {
            unsupported = true;
            ImmersivePortals.LOG
                .warn("Unable to initialize the portal shader budget. Using portal framebuffers.", failure);
            closeAdapter();
        }
    }

    public void endFrame() {
        if (pool != null) pool.end();
    }

    public void idleFrame() {
        if (transferring == this) finishUnclaimed(Minecraft.getMinecraft());
        primaryDrawn = false;
        if (pool == null || transferring == this) return;
        pool.idle(System.nanoTime());
    }

    public void releaseIdle() {
        if (pool == null || !pool.retainIdle()) {
            close();
            return;
        }
        focus.rendered(null);
        PortalEntityMaterials.clear();
    }

    private record Branch(PortalShaderPool.Slot slot, View root, Branch parent, List<View> layers,
        List<PortalStencil.Opening> outputs) {

        private Branch(PortalShaderPool.Slot slot, View root, Branch parent) {
            this(slot, root, parent, new ArrayList<>(), new ArrayList<>());
        }
    }

    /**
     * Returns zero to use the normal portal framebuffer.
     */
    public int draw(Minecraft client, List<View> views) {
        return draw(client, views, null);
    }

    protected int draw(Minecraft client, List<View> views, PortalSurface cameraMask) {
        var view = views.get(0);
        if (pool == null || !enabled(client)) return 0;
        try {
            var first = pool.acquire(view);
            if (first == null) return 0;
            int texture = views.size() == 1 ? drawView(client, view, views, List.of(), first)
                : drawNested(client, views, first);
            if (texture != 0 && cameraMask != null) first.adapter()
                .maskCamera(cameraMask);
            if (texture != 0 && !primaryDrawn) {
                primaryDrawn = true;
                focus.rendered(
                    view.node()
                        .portal()
                        .id());
            }
            return texture;
        } catch (RuntimeException | LinkageError failure) {
            unsupported = true;
            ImmersivePortals.LOG.warn("Unable to use an isolated shader view. Using the portal framebuffer.", failure);
            closeAdapter();
            return 0;
        }
    }

    private int drawView(Minecraft client, View root, List<View> layers, List<PortalStencil.Opening> outputs,
        PortalShaderPool.Slot slot) {
        try {
            return slot.adapter()
                .draw(client, root, layers, outputs, slot);
        } catch (RuntimeException failure) {
            pool.failed(root, slot, failure);
            return 0;
        }
    }

    private int drawNested(Minecraft client, List<View> views, PortalShaderPool.Slot first) {
        var owners = new IdentityHashMap<View, Branch>();
        var passes = new ArrayList<Branch>();
        for (var view : views) {
            var parent = owners.get(view.parent());
            // Once a view shares its parent's stencil, keep that subtree in the same depth space.
            var slot = parent == null ? first : parent.root() == view.parent() ? pool.acquire(view) : null;
            var pass = slot == null ? parent : new Branch(slot, view, parent);
            if (slot != null) {
                passes.add(pass);
                if (parent != null) parent.outputs()
                    .add(view.opening());
            }
            pass.layers()
                .add(view);
            owners.put(view, pass);
        }
        for (var pass : passes) {
            var slot = pass.slot();
            if (drawView(client, pass.root(), pass.layers(), pass.outputs(), slot) == 0) return 0;
        }
        // Each parent's final pass preserves its opaque depth texture. Composite only covered child pixels
        // into that output, deepest first, so that each sky and post-process runs exactly once.
        for (int i = passes.size() - 1; i > 0; i--) {
            var pass = passes.get(i);
            pass.parent()
                .slot()
                .adapter()
                .composite(
                    client,
                    pass.root(),
                    pass.slot()
                        .adapter().target);
        }
        return first.adapter().target.framebufferTexture;
    }

    /**
     * The next call to the normal pipeline factory can take this view once, for the matching destination.
     */
    public void transfer(int sourceDimension) {
        focus.rendered(null);
        boolean ready = pool != null && pool.canTransfer();
        if (TRACE) ImmersivePortals.LOG
            .info("Portal shader handoff requested. Isolated={} changing={}", ready, PortalHandoff.changingDimension());
        var network = Minecraft.getMinecraft()
            .getNetHandler();
        if (network != null && ready && PortalConfig.reuseDimensionShaders && PortalHandoff.transferringView()) {
            if (transferring != this) cancelTransfer();
            transferSource = sourceDimension;
            transferConnection = new WeakReference<>(network);
            transferring = this;
        } else close();
    }

    public static void cancelTransfer() {
        primaryOwner.clear();
        primaryHistory = null;
        var candidate = transferring;
        if (candidate != null) candidate.closeAdapter();
    }

    /**
     * Same-name dimensions can reuse Iris's main pipeline without ever calling its factory. By RenderWorldLast
     * the destination's primary pipeline is already selected, so an unclaimed transfer can be released.
     */
    private void finishUnclaimed(Minecraft client) {
        if (transferring != this) return;
        if (!PortalHandoff.transferringView() || client.getNetHandler() == null
            || client.getNetHandler() != transferConnection.get()
            || client.theWorld != null && PortalHandoff.destinationPoint(client.theWorld.provider.dimensionId) != null)
            cancelTransfer();
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    public void prepareTerrain(PortalSnapshot face) {
        if (pool == null || !PortalConfig.prepareDimensions
            || !PortalConfig.reuseDimensionShaders
            || !PortalConfig.shaderPortals
            || !PortalConfig.dimensionShaders
            || !PortalConfig.seamlessTravel) return;
        int dimension = Integer.parseInt(face.targetDimension());
        var candidate = pool.destination(dimension, null, face.id());
        if (candidate == null || !candidate.root()
            || !face.id()
                .equals(candidate.owner.id())
            || System.nanoTime() - candidate.rendered > 500_000_000L
            || candidate.pack != Iris.getCurrentPack()
                .orElse(null))
            return;
        RoxyShaderWarmup.prepare(dimension, candidate.pipeline);
    }

    private Adapter destination() {
        var client = Minecraft.getMinecraft();
        var world = client.theWorld;
        if (world == null || pool == null
            || client.getNetHandler() == null
            || client.getNetHandler() != transferConnection.get()) return null;
        int dimension = world.provider.dimensionId;
        var point = PortalHandoff.destinationPoint(dimension);
        if (point == null) return null;
        return pool.destination(dimension, point, PortalHandoff.terrainFace());
    }

    /**
     * Reuse the source pipeline for the reverse view without increasing the number of GPU targets.
     */
    @Optional.Method(modid = Mods.Id.ANGELICA)
    public static Object exchange(String source, String destination, Object active) {
        var candidate = transferring;
        if (candidate == null || !PortalHandoff.transferringView()
            || !PortalConfig.dimensionShaders
            || !PortalConfig.reuseDimensionShaders
            || !PortalConfig.shaderPortals) return null;
        try {
            var selected = candidate.destination();
            if (selected == null) return null;
            var main = Minecraft.getMinecraft()
                .getFramebuffer();
            var next = selected.exchange(source, destination, active, candidate.transferSource);
            if (next != null) {
                transferring = null;
                candidate.transferConnection.clear();
                candidate.pool.exchanged(selected, main.framebufferWidth, main.framebufferHeight);
            }
            return next;
        } catch (RuntimeException | LinkageError error) {
            ImmersivePortals.LOG.warn("Unable to keep the reverse view. Continuing with normal teardown.", error);
            return null;
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    public static Object take(String dimensionName) {
        var candidate = transferring;
        if (TRACE) ImmersivePortals.LOG.info(
            "Portal shader factory target={} handoff={} changing={}",
            dimensionName,
            candidate != null,
            PortalHandoff.changingDimension());
        if (candidate == null) return null;
        transferring = null;
        try {
            if (PortalHandoff.transferringView() && PortalConfig.dimensionShaders
                && PortalConfig.reuseDimensionShaders
                && PortalConfig.shaderPortals) {
                var selected = candidate.destination();
                return selected == null ? null : selected.take(dimensionName);
            }
            return null;
        } catch (RuntimeException | LinkageError error) {
            ImmersivePortals.LOG.warn("Unable to hand off a portal shader. Building a new pipeline.", error);
            return null;
        } finally {
            candidate.closeAdapter();
        }
    }

    private void closeAdapter() {
        focus.rendered(null);
        lighting.clear();
        transferConnection.clear();
        if (transferring == this) transferring = null;
        if (pool == null) return;
        try {
            pool.close();
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn("Unable to release a dimension shader target", failure);
        } finally {
            pool = null;
        }
    }

    @Override
    public void close() {
        if (Mods.angelicaRenderer()) PortalEntityMaterials.clear();
        closeAdapter();
        unsupported = false;
    }

    public static class Adapter implements AutoCloseable {

        private final FloatBuffer projection = BufferUtils.createFloatBuffer(16);
        private final FloatBuffer model = BufferUtils.createFloatBuffer(16);
        private final FloatBuffer matrix = BufferUtils.createFloatBuffer(16);
        private final DoubleBuffer plane = BufferUtils.createDoubleBuffer(4);
        private final DoubleBuffer clip = BufferUtils.createDoubleBuffer(4);
        private final Vector3d position = new Vector3d();
        private final PortalShaders shaders = new PortalShaders(false);
        private final PortalShadowPass shadows = new PortalShadowPass();
        private final PortalShaderHistory matrices = new PortalShaderHistory();
        private final List<PortalStencil.Opening> masks = new ArrayList<>();
        private final Vector3d entity = new Vector3d();
        private final Vector3d camera = new Vector3d();
        private final Vector3i block = new Vector3i();
        private Framebuffer target;
        private DeferredWorldRenderingPipeline pipeline;
        private ShaderPack pack;
        private int dimension;
        private String name;
        private long rendered;
        private long transferUntil;
        private int nestedState;
        private int shadowSize;
        private PortalShaderPool.Path owner;
        private WeakReference<EntityLivingBase> observer = new WeakReference<>(null);
        private int perspective;
        private Vec3D eye;
        private boolean traced;

        public int dimension() {
            return dimension;
        }

        public int shadowSize() {
            return shadowSize;
        }

        public boolean matches(View view) {
            return pipeline != null && view.dimension() == dimension
                && view.name()
                    .equals(name);
        }

        public boolean available() {
            return resident() && rendered != 0 && eye != null;
        }

        public boolean resident() {
            return pipeline != null && target != null;
        }

        public boolean canTransfer(long now) {
            return resident() && transferUntil != 0 && transferUntil - now > 0;
        }

        public double distanceTo(Vec3D point) {
            return eye == null ? Double.POSITIVE_INFINITY : eye.distanceSquaredTo(point);
        }

        public boolean root() {
            return owner != null && owner.parent() == null;
        }

        private static boolean localShadows() {
            return PortalShadowPass.supported() && PortalCompatibility.angelicaOpenGl()
                && Iris.getPipelineManager()
                    .getPipelineNullable() instanceof DeferredWorldRenderingPipeline active
                && active.getShadowRenderer() != null;
        }

        private WorldRenderingPipeline exchange(String previous, String requested, Object active, int source) {
            if (!(active instanceof DeferredWorldRenderingPipeline primary) || primary == pipeline
                || primary.isRenderingLevelGeometry()
                || !(primary instanceof PortalShaderLayout layout)
                || previous == null
                || previous.equals(requested)
                || dimension == source) return null;
            layout.ipclassic$captureLayout();
            int previousShadowSize = primary.getShadowRenderer() == null ? 0 : layout.ipclassic$shadowResolution();
            PortalShadowPass.detach(primary.getShadowRenderer());
            // Release GL queries and Forge stencil bits while both pipelines still have their original owners.
            // Keep the camera history until take() adopts it into the destination.
            clearAttachments();
            var next = take(requested);
            if (next == null) return null;
            // Each pipeline will notice the other framebuffer's depth version and reattach before clearing.
            pipeline = primary;
            name = previous;
            dimension = source;
            shadowSize = previousShadowSize;
            clearHistory();
            transferUntil = System.nanoTime() + PortalShaderPool.KEEP_NANOS;
            return next;
        }

        private WorldRenderingPipeline take(String requested) {
            var client = Minecraft.getMinecraft();
            var main = client.getFramebuffer();
            // The main pipeline has already been torn down here. IrisApi.isShaderPackInUse() is false
            // inside the host factory, so use the identity of the still-loaded shader pack.
            if (TRACE && target != null) ImmersivePortals.LOG.info(
                "Portal shader candidate {} scene={} client={} pack={} size={}x{} main={}x{} depth={} ageMs={} layout={}",
                name,
                dimension,
                client.theWorld == null ? null : client.theWorld.provider.dimensionId,
                pack == Iris.getCurrentPack()
                    .orElse(null),
                target.framebufferWidth,
                target.framebufferHeight,
                main.framebufferWidth,
                main.framebufferHeight,
                independentDepth(main, pipeline),
                rendered == 0 ? -1 : (System.nanoTime() - rendered) / 1_000_000L,
                pipeline instanceof PortalShaderLayout);
            if (!canTransfer(System.nanoTime()) || !requested.equals(name)
                || client.theWorld == null
                || client.theWorld.provider.dimensionId != dimension
                || pack != Iris.getCurrentPack()
                    .orElse(null)
                || !independentDepth(main, pipeline)
                || !(pipeline instanceof PortalShaderLayout layout)
                || !layout.ipclassic$applyLayout()) return null;
            // The next beginLevelRendering resizes all screen targets and reattaches the new depth texture.
            // The native constructor normally clears this position-only cache on a dimension change.
            if (Mods.angelicaRenderer()) BlockRenderingSettings.clearTeNbtCache();
            var landing = PortalHandoff.destinationPoint(dimension);
            boolean continuous = root() && owner.id()
                .equals(PortalHandoff.terrainFace())
                && landing != null
                && distanceTo(landing) <= 16
                && System.nanoTime() - rendered <= 500_000_000L
                && client.gameSettings.thirdPersonView == perspective
                && target.framebufferWidth == main.framebufferWidth
                && target.framebufferHeight == main.framebufferHeight;
            primaryOwner.clear();
            primaryHistory = null;
            if (continuous) matrices.transfer();
            else if (Mods.angelicaRenderer()) {
                primaryOwner = new WeakReference<>(layout);
                primaryHistory = new PortalShaderHistory();
                primaryHistory.begin();
            }
            PortalShadowPass.transfer();
            ImmersivePortals.LOG
                .info("Handed the {} portal pipeline to Angelica with camera history={}", requested, continuous);
            var result = pipeline;
            pipeline = null;
            return result;
        }

        private boolean independentDepth(Framebuffer main, DeferredWorldRenderingPipeline active) {
            int version = ((IRenderTargetExt) target).iris$getDepthBufferVersion();
            if (active instanceof DepthVersions tagged) version = tagged.ipclassic$viewDepthVersion(version);
            return version != ((IRenderTargetExt) main).iris$getDepthBufferVersion();
        }

        private static boolean active() {
            return PortalCompatibility.angelicaOpenGl() && IrisApi.getInstance()
                .isShaderPackInUse();
        }

        private int draw(Minecraft client, View view, List<View> views, List<PortalStencil.Opening> outputs,
            PortalShaderPool.Slot slot) {
            if (!active()) return 0;
            var manager = Iris.getPipelineManager();
            var primary = manager.getPipelineNullable();
            if (!(primary instanceof DeferredWorldRenderingPipeline deferred) || deferred.isRenderingLevelGeometry()
                || !(manager instanceof AccessorPortalPipeline selector)
                || !(client instanceof AccessorPortalFramebuffer framebuffer)) return 0;
            var active = Iris.getCurrentPack()
                .orElse(null);
            if (active == null) return 0;
            var main = client.getFramebuffer();
            if (!(main instanceof IRenderTargetExt)) return 0;

            BatchStateGuard.beforeChange();
            try (var ignored = new PortalRenderState(clip, null)) {
                boolean resize = target == null || target.framebufferWidth != slot.width()
                    || target.framebufferHeight != slot.height()
                    || PortalConfig.reuseDimensionShaders && !independentDepth(main, deferred);
                if (active != pack || !matches(view)) {
                    dispose(false);
                    name = view.name();
                    pack = active;
                    dimension = view.dimension();
                }
                if (resize) {
                    // Angelica resizes the existing render targets on the next beginLevelRendering().
                    if (target == null) target = new Framebuffer(slot.width(), slot.height(), true);
                    else {
                        if (Mods.roxyTerrain()) RoxyPortalDepth.release(target);
                        target.createBindFramebuffer(slot.width(), slot.height());
                    }
                    // Older renderers and DH need distinct native versions for a moved pipeline.
                    if (PortalConfig.reuseDimensionShaders && !independentDepth(main, deferred)) {
                        target.createBindFramebuffer(slot.width(), slot.height());
                    }
                    target.setFramebufferFilter(GL11.GL_LINEAR);
                    clearView();
                }
                var state = RenderingState.INSTANCE;
                position.set(state.getCameraPosition());
                state.getProjectionMatrix()
                    .get(projection.clear());
                state.getModelViewMatrix()
                    .get(model.clear());
                var host = Camera.INSTANCE;
                entity.set(host.getEntityPos());
                camera.set(host.getPos());
                block.set(host.getBlockPos());
                // A camera switch can keep the same portal UUID and target size while changing every temporal sample.
                if (owner != null && (!slot.owner()
                    .equals(owner) || observer.get() != client.renderViewEntity
                    || perspective != client.gameSettings.thirdPersonView
                    || eye != null && eye.distanceSquaredTo(
                        view.camera()
                            .eye())
                        > 16 * 16))
                    clearView();
                if (observer.get() != client.renderViewEntity) observer = new WeakReference<>(client.renderViewEntity);
                perspective = client.gameSettings.thirdPersonView;
                owner = slot.owner();
                matrices.begin();
                view.enter();
                drawing = Thread.currentThread();
                output = target;
                scene = view.environment();
                history = matrices;
                try (var shadowState = shadows.enter(view)) {
                    framebuffer.ipclassic$framebuffer(target);
                    setup(view, state);
                    if (pipeline == null) {
                        var programs = PortalShaderProgram.resolve(pack, view.name(), dimension);
                        long started = System.nanoTime();
                        pipeline = new DeferredWorldRenderingPipeline(programs);
                        PortalShaderPool.pipelineBuilt(started);
                        shadowSize = pipeline.getShadowRenderer() == null ? 0
                            : programs.getPackDirectives()
                                .getShadowDirectives()
                                .getResolution();
                        ImmersivePortals.LOG.info(
                            "Drawing portal into {} ({}) with {} at {}x{}",
                            view.name(),
                            dimension,
                            Iris.getCurrentPackName(),
                            slot.width(),
                            slot.height());
                    }
                    selector.ipclassic$pipeline(pipeline);
                    target.bindFramebuffer(true);
                    eye = null;
                    transferUntil = 0;
                    if (!render(client, main, views, outputs)) return 0;
                    overlays(client, view, views);
                    eye = view.camera()
                        .eye();
                    rendered = System.nanoTime();
                    transferUntil = rendered + PortalShaderPool.IDLE_NANOS;
                } finally {
                    try {
                        BatchStateGuard.beforeChange();
                        Program.unbind();
                    } finally {
                        if (manager.getPipelineNullable() == pipeline) selector.ipclassic$pipeline(primary);
                        framebuffer.ipclassic$framebuffer(main);
                        drawing = null;
                        output = null;
                        scene = null;
                        history = null;
                        view.leave();
                        host.getEntityPos()
                            .set(entity);
                        host.getPos()
                            .set(camera);
                        host.getBlockPos()
                            .set(block.x, block.y, block.z);
                        state.setCameraPosition(position.x, position.y, position.z);
                        state.setProjectionMatrix(projection);
                        state.setModelViewMatrix(model);
                    }
                }
            }
            return target.framebufferTexture;
        }

        private void maskCamera(PortalSurface mask) {
            BatchStateGuard.beforeChange();
            try (var ignored = new PortalRenderState(clip, null)) {
                target.bindFramebuffer(true);
                mask.maskCamera();
            }
        }

        private void composite(Minecraft client, View view, Framebuffer child) {
            var parent = view.parent();
            var opening = view.opening()
                .surface();
            boolean translucent = parent.meshes()
                .stream()
                .anyMatch(PortalSectionMesh::hasTranslucent);
            int bit = -1;
            try (var ignored = new PortalRenderState(clip, null)) {
                target.bindFramebuffer(true);
                opening.scissor(target.framebufferWidth, target.framebufferHeight);
                GL11.glColorMask(true, true, true, true);
                if (!masks.isEmpty()) {
                    shaders.selectOutput(target, opening);
                } else if (translucent) {
                    bit = MinecraftForgeClient.reserveStencilBit();
                    if (bit < 0 || bit >= GL11.glGetInteger(GL11.GL_STENCIL_BITS)) {
                        translucent = false;
                    } else {
                        int mask = 1 << bit;
                        GL11.glEnable(GL11.GL_STENCIL_TEST);
                        GL11.glStencilMask(mask);
                        GL11.glClearStencil(0);
                        GL11.glClear(GL11.GL_STENCIL_BUFFER_BIT);
                        GL11.glStencilFunc(GL11.GL_ALWAYS, mask, mask);
                        GL11.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_REPLACE);
                    }
                }
                opening.composite(child.framebufferTexture, 1, 1);
                if (translucent) {
                    BatchStateGuard.beforeChange();
                    if (bit >= 0) {
                        GL11.glStencilFunc(GL11.GL_EQUAL, 1 << bit, 1 << bit);
                        GL11.glStencilOp(GL11.GL_KEEP, GL11.GL_KEEP, GL11.GL_KEEP);
                        GL11.glStencilMask(0);
                    }
                    foreground(client, parent);
                }
            } finally {
                if (bit >= 0) MinecraftForgeClient.releaseStencilBit(bit);
            }
        }

        /**
         * The new aperture depth rejects parent glass behind the child. Replay only the surviving foreground.
         */
        private void foreground(Minecraft client, View parent) {
            parent.enter();
            try {
                parent.environment()
                    .applyFog(matrix);
                OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
                client.getTextureManager()
                    .bindTexture(TextureMap.locationBlocksTexture);
                GL11.glEnable(GL11.GL_TEXTURE_2D);
                GL11.glEnable(GL11.GL_CULL_FACE);
                GL11.glCullFace(GL11.GL_BACK);
                GL11.glDepthMask(false);
                GL11.glEnable(GL11.GL_ALPHA_TEST);
                GL11.glAlphaFunc(GL11.GL_GREATER, 0.1f);
                GL11.glShadeModel(GL11.GL_SMOOTH);
                GL11.glEnable(GL11.GL_BLEND);
                OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
                terrain(client, parent, 1);
                BatchStateGuard.beforeChange();
            } finally {
                try {
                    PortalCurveClip.finishLayer();
                } finally {
                    parent.leave();
                }
            }
        }

        private void setup(View view, RenderingState state) {
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL11.glDisable(GL11.GL_STENCIL_TEST);
            GL11.glDisable(GL11.GL_BLEND);
            GL11.glColorMask(true, true, true, true);
            GL11.glDepthMask(true);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthFunc(GL11.GL_LEQUAL);
            GL11.glClearDepth(1);
            target.framebufferClear();
            target.bindFramebuffer(true);
            var camera = view.camera();
            camera.applySky(matrix);
            camera.writeView(state.getProjectionBuffer(), state.getModelViewBuffer());
            state.getProjectionMatrix()
                .set(state.getProjectionBuffer());
            state.getModelViewMatrix()
                .set(state.getModelViewBuffer());
            if (Mods.roxyTerrain()) RoxyPortalDepth
                .capture(target, state.getProjectionMatrix(), state.getModelViewMatrix(), matrices.firstFrame());
            var eye = camera.eye();
            state.setCameraPosition(eye.x(), eye.y(), eye.z());
            var host = Camera.INSTANCE;
            host.getEntityPos()
                .set(eye.x(), eye.y(), eye.z());
            host.getPos()
                .set(eye.x(), eye.y(), eye.z());
            host.getBlockPos()
                .set((int) Math.floor(eye.x()), (int) Math.floor(eye.y()), (int) Math.floor(eye.z()));
            view.environment()
                .applyFog(matrix);
        }

        private enum Layer {
            OPAQUE,
            TRANSLUCENT,
            ISOLATED_TRANSLUCENT
        }

        private boolean render(Minecraft client, Framebuffer main, List<View> views,
            List<PortalStencil.Opening> outputs) {
            pipeline.beginLevelRendering();
            try {
                pipeline.renderShadows(client.entityRenderer, Camera.INSTANCE);
                celestialBodies(client, views.get(0));
                boolean masked = views.size() > 1;
                if (!masked && !masks.isEmpty()) {
                    masks.clear();
                    shaders.close();
                }
                boolean ready = !masked || prepareMasks(client, views, outputs);
                if (TRACE) {
                    int next = !masked ? 0 : ready ? views.size() : -views.size();
                    if (next != 0 && nestedState != next) ImmersivePortals.LOG.info(
                        "Portal nested shader root={} views={} sharedDepth={} dimensions={}",
                        dimension,
                        views.size(),
                        ready,
                        views.stream()
                            .map(View::dimension)
                            .toList());
                    nestedState = next;
                }
                if (ready) drawLayers(client, views, masked, Layer.OPAQUE);
                pipeline.beginHand();
                pipeline.beginTranslucents();
                if (ready) {
                    /*
                     * A parent must keep its opaque depth for later child compositing, even without a stencil.
                     */
                    int depth = ((IRenderTargetExt) target).iris$getDepthTextureId();
                    boolean isolated = !masked && outputs.isEmpty()
                        && depth > 0
                        && depth != ((IRenderTargetExt) main).iris$getDepthTextureId();
                    drawLayers(client, views, masked, isolated ? Layer.ISOLATED_TRANSLUCENT : Layer.TRANSLUCENT);
                }
                return ready;
            } finally {
                pipeline.finalizeLevelRendering();
            }
        }

        private void celestialBodies(Minecraft client, View view) {
            var environment = view.environment();
            boolean end = environment.hasEndSky();
            boolean custom = environment.hasSkyRenderer();
            if (!custom && !end && (!environment.hasSky() || environment.rain() >= 1)) return;
            boolean bodies = !end && PortalCompatibility.celestialBodies(false);
            boolean sun = bodies && pipeline.shouldRenderSun();
            boolean moon = bodies && pipeline.shouldRenderMoon();
            boolean stars = !end && pipeline.shouldRenderStars() && environment.starsVisible();
            if (!custom && !end && !sun && !moon && !stars) return;
            var phase = pipeline.getPhase();
            BatchStateGuard.beforeChange();
            GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
            try {
                view.camera()
                    .applySky(matrix);
                GL11.glPushMatrix();
                try {
                    if (custom) {
                        pipeline.setPhase(WorldRenderingPhase.SKY);
                        pipeline.rebindCurrentPass();
                        if (environment.drawSkyRenderer(client)) {
                            BatchStateGuard.beforeChange();
                            return;
                        }
                    }
                    if (end) {
                        environment.beginEndSky(client);
                        pipeline.setPhase(WorldRenderingPhase.SKY);
                        pipeline.rebindCurrentPass();
                        environment.drawEndSky();
                    } else environment.beginCelestials(pipeline.getSunPathRotation());
                    if (sun) {
                        pipeline.setPhase(WorldRenderingPhase.SUN);
                        pipeline.rebindCurrentPass();
                        environment.sun(client);
                    }
                    if (moon) {
                        pipeline.setPhase(WorldRenderingPhase.MOON);
                        pipeline.rebindCurrentPass();
                        environment.moon(client);
                    }
                    if (stars) {
                        pipeline.setPhase(WorldRenderingPhase.STARS);
                        pipeline.rebindCurrentPass();
                        environment.stars(client);
                    }
                    BatchStateGuard.beforeChange();
                } finally {
                    GL11.glMatrixMode(GL11.GL_MODELVIEW);
                    GL11.glPopMatrix();
                }
            } finally {
                GL11.glPopAttrib();
                pipeline.setPhase(phase);
                pipeline.rebindCurrentPass();
            }
        }

        private boolean prepareMasks(Minecraft client, List<View> views, List<PortalStencil.Opening> outputs) {
            masks.clear();
            for (var view : views) {
                var opening = view.opening();
                if (masks.isEmpty() && opening.parent() != null)
                    opening = new PortalStencil.Opening(opening.surface(), null, opening.portal(), opening.eye());
                masks.add(opening);
            }
            // These direct children participate in the common depth test, then receive their own final color.
            masks.addAll(outputs);
            // A pack without shared depth/stencil must fall back with the entire subtree intact.
            return shaders.prepare(client, masks);
        }

        private void drawLayers(Minecraft client, List<View> views, boolean masked, Layer layer) {
            var root = views.get(0);
            try {
                for (int i = 0; i < views.size(); i++) {
                    var view = views.get(layer == Layer.OPAQUE ? i : views.size() - 1 - i);
                    drawLayer(client, root, view, masked, layer);
                }
            } finally {
                // Deferred lighting and the final pass use the root's atmosphere.
                selectEnvironment(root.environment());
            }
        }

        private void overlays(Minecraft client, View root, List<View> views) {
            for (int i = views.size() - 1; i >= 0; i--) {
                var view = views.get(i);
                var surface = masks.isEmpty() ? null
                    : view.opening()
                        .surface();
                view.enterAfter(root);
                try {
                    shaders.overlays(
                        client,
                        surface,
                        view.node(),
                        view.camera(),
                        view.dimension(),
                        view.partialTicks(),
                        view.meshes(),
                        view.crossing(),
                        matrix,
                        plane);
                } finally {
                    view.leaveAfter(root);
                }
            }
        }

        private void selectEnvironment(PortalEnvironment next) {
            if (scene == next) return;
            BatchStateGuard.beforeChange();
            scene = next;
            next.applyFog(matrix);
            // Angelica caches common uniforms and dependent expressions in the pipeline.
            // Sample them without advancing camera history or smoothing a second time.
            pipeline.getCustomUniforms()
                .update();
        }

        private void drawLayer(Minecraft client, View root, View view, boolean masked, Layer layer) {
            var surface = masked ? view.opening()
                .surface() : null;
            var actors = view.actors();
            view.enterAfter(root);
            try {
                selectEnvironment(view.environment());
                if (layer == Layer.OPAQUE) {
                    shaders.draw(
                        client,
                        surface,
                        view.partialTicks(),
                        () -> terrain(client, view, 0),
                        actors == null || actors.isEmpty() ? null : () -> actors.draw(0),
                        PortalBlockEffects.has(view.dimension())
                            ? () -> PortalBlockEffects
                                .draw(client, view.camera(), view.dimension(), view.partialTicks())
                            : null);
                } else {
                    shaders.drawTranslucent(
                        client,
                        surface,
                        view.partialTicks(),
                        () -> translucentTerrain(client, view, layer),
                        actors == null || actors.isEmpty() ? null : () -> actors.draw(1),
                        view.environment()
                            .weather(),
                        masked && !view.node()
                            .children()
                            .isEmpty()
                            && view.meshes()
                                .stream()
                                .anyMatch(PortalSectionMesh::hasTranslucent));
                }
            } finally {
                view.leaveAfter(root);
            }
        }

        private void translucentTerrain(Minecraft client, View view, Layer layer) {
            if (layer != Layer.ISOLATED_TRANSLUCENT) {
                terrain(client, view, 1);
                return;
            }
            /*
             * Iris detects glass and water by comparing translucent depth with its opaque copy.
             */
            GL11.glDepthMask(true);
            try {
                terrain(client, view, 1);
            } finally {
                GL11.glDepthMask(false);
            }
        }

        private void terrain(Minecraft client, View view, int pass) {
            var camera = view.camera();
            if (view.crossing()) camera.applySky(matrix);
            else {
                var portal = view.node()
                    .portal();
                camera.applyTerrain(matrix, plane, portal);
                PortalCurveClip.install(portal, camera.eye(), false);
            }
            view.lightmap()
                .bind(client, view.dimension(), view.environment(), view.partialTicks());
            var meshes = view.meshes();
            if (pass == 0) PortalMeshCache.drawViewOpaque(meshes, camera.eye());
            else PortalSectionMesh.drawTranslucent(meshes, camera.eye(), view.sort());
            if (TRACE && !traced && pass == 0 && !meshes.isEmpty()) {
                traced = true;
                var environment = view.environment();
                ImmersivePortals.LOG.info(
                    "Portal opaque id={} dimension={} pipeline={} program={} target={} shadow={} sky={} ambient={} angle={} eyeLight={} sections={}",
                    owner.id(),
                    dimension,
                    System.identityHashCode(pipeline),
                    GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM),
                    target.framebufferObject,
                    shadowSize,
                    environment.hasSky(),
                    environment.ambient(),
                    environment.angle(),
                    environment.eyeLight(),
                    meshes.size());
            }
        }

        public void suspend() {
            try (var ignored = new PortalRenderState()) {
                PortalShadowPass.detach(pipeline.getShadowRenderer());
                /*
                 * Keep the authorized destination warm after a camera turn.
                 */
                long until = transferUntil;
                clearView();
                transferUntil = until;
            }
        }

        private void clearView() {
            clearHistory();
            clearAttachments();
        }

        private void clearHistory() {
            rendered = 0;
            transferUntil = 0;
            owner = null;
            observer.clear();
            eye = null;
            nestedState = 0;
            traced = false;
            matrices.clear();
            masks.clear();
        }

        private void clearAttachments() {
            try {
                shadows.reset();
            } finally {
                shaders.close();
            }
        }

        private void dispose(boolean releaseTarget) {
            try {
                if (pipeline != null) {
                    // The native discard path unbinds samplers before deleting their backing textures.
                    var manager = Iris.getPipelineManager();
                    if (manager != null && Mods.Angelica.atLeast("2.2.28")) manager.discardPipeline(pipeline);
                    else pipeline.destroy();
                }
            } finally {
                pipeline = null;
                pack = null;
                try {
                    clearView();
                } finally {
                    if (releaseTarget && target != null) {
                        var old = target;
                        target = null;
                        try {
                            if (Mods.roxyTerrain()) RoxyPortalDepth.release(old);
                        } finally {
                            old.deleteFramebuffer();
                        }
                    }
                }
            }
        }

        @Override
        public void close() {
            if (target == null && pipeline == null) return;
            try (var ignored = new PortalRenderState()) {
                dispose(true);
            }
        }
    }
}
