package dev.immersiveportals.classic.client.render;

import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.List;

import net.coderbot.iris.Iris;
import net.coderbot.iris.compat.dh.DHCompat;
import net.coderbot.iris.gui.option.IrisVideoSettings;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.pipeline.ShadowRenderer;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.shaderpack.PackDirectives;
import net.coderbot.iris.shaderpack.PackShadowDirectives;
import net.coderbot.iris.shaderpack.ShadowCullState;
import net.coderbot.iris.shadow.ShadowMatrices;
import net.coderbot.iris.shadows.ShadowRenderTargets;
import net.coderbot.iris.shadows.frustum.BoxCuller;
import net.coderbot.iris.shadows.frustum.CullEverythingFrustum;
import net.coderbot.iris.shadows.frustum.advanced.AdvancedShadowCullingFrustum;
import net.coderbot.iris.shadows.frustum.advanced.SafeZoneCullingFrustum;
import net.coderbot.iris.shadows.frustum.fallback.BoxCullingFrustum;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.entity.Entity;

import org.embeddedt.embeddium.impl.render.viewport.frustum.Frustum;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import com.gtnewhorizons.angelica.compat.mojang.GameModeUtil;
import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.rendering.RenderingState;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.mixins.late.AccessorPortalShadows;

public class PortalShadowPass implements AutoCloseable {

    private static final boolean SUPPORTED = Mods.angelicaRenderer();
    private static final boolean TRACE = Boolean.getBoolean("ipclassic.debugTransfer");
    private static PortalShadowPass current;
    private final Matrix4f model = new Matrix4f();
    private final Matrix4f projection = new Matrix4f();
    private final FloatBuffer matrix = BufferUtils.createFloatBuffer(16);
    private final List<PortalSectionMesh> extraTerrain = new ArrayList<>();
    private PortalShaderView.View view;
    private Culling culling;
    private ActorCulling actorCulling;
    private ShadowRenderTargets targets;
    private float angle;
    private boolean relaid;
    private boolean reported;
    private ShadowRenderTargets verifiedTargets;
    private int verified;
    private int alternate;
    private int verifiedDepth;
    private int query;
    private int sampleDelay;

    public static boolean supported() {
        return SUPPORTED;
    }

    /**
     * The old primary becomes a reverse view. Its native shadow pass can retain the whole departing world
     * through the previous entity list. Its pending search and terrain snapshot also belong to that world.
     */
    public static void detach(ShadowRenderer renderer) {
        if (!SUPPORTED || ShadowRenderer.ACTIVE || !(renderer instanceof AccessorPortalShadows previous)) return;
        previous.ipclassic$renderedEntities()
            .clear();
        previous.ipclassic$graphAngle(Float.NaN);
        previous.ipclassic$searchPending(false);
        // Expire Angelica's 250 ms terrain reuse window even when returning through the door immediately.
        previous.ipclassic$lastRelay(System.nanoTime() - 1_000_000_000L);
    }

    /**
     * The normal constructor invalidates the previous dimension's cached sun angle. Handoff bypasses it.
     */
    public static void transfer() {
        if (!SUPPORTED || ShadowRenderer.ACTIVE) return;
        AccessorPortalShadows.ipclassic$angle(Float.NaN);
        ShadowRenderer.SHADOW_TERRAIN_RELAID = true;
    }

    /**
     * The constructor of a new shader pipeline also updates the global shadow angle.
     */
    public PortalShadowPass enter(PortalShaderView.View next) {
        if (!SUPPORTED || ShadowRenderer.ACTIVE || current != null) return null;
        angle = AccessorPortalShadows.ipclassic$angle();
        relaid = ShadowRenderer.SHADOW_TERRAIN_RELAID;
        targets = ShadowRenderer.CURRENT_TARGETS;
        model.set(ShadowRenderer.MODELVIEW);
        projection.set(ShadowRenderer.PROJECTION);
        AccessorPortalShadows.ipclassic$angle(Float.NaN);
        view = next;
        current = this;
        return this;
    }

    public static void render(ShadowRenderer renderer, PackDirectives directives) {
        var pass = current;
        if (pass == null || directives == null || !PortalConfig.portalShadows) return;
        pass.draw((AccessorPortalShadows) renderer, directives);
    }

    private void draw(AccessorPortalShadows renderer, PackDirectives directives) {
        var pack = directives.getShadowDirectives();
        var pipeline = Iris.getPipelineManager()
            .getPipelineNullable();
        if (pipeline == null) return;
        var phase = pipeline.getPhase();
        ShadowRenderer.ACTIVE = true;
        ShadowRenderer.SHADOW_TERRAIN_RELAID = true;
        ShadowRenderer.CURRENT_TARGETS = renderer.ipclassic$targets();
        try {
            ShadowRenderer.MODELVIEW.set(
                ShadowRenderer.createShadowModelView(directives.getSunPathRotation(), pack.getIntervalSize())
                    .peek()
                    .getModel());
            ShadowRenderer.PROJECTION.set(projection(pack));
            if (culling == null) culling = new Culling();
            var eye = view.camera()
                .eye();
            var frustum = culling.prepare(renderer, pack, eye, pack.getDistanceRenderMul());
            if (pack.getFov() == null && (pack.shouldRenderTerrain() || pack.shouldRenderTranslucent())
                && !(frustum instanceof CullEverythingFrustum)
                && !view.meshes()
                    .isEmpty()) {
                var light = culling.direction(renderer);
                if (light != null) {
                    var parentEye = view.parent() == null ? eye
                        : view.parent()
                            .camera()
                            .eye();
                    int radius = PortalRenderer.radius(Minecraft.getMinecraft(), view.node(), parentEye);
                    PortalMeshCache.cachedShadows(view, light, pack.getDistance(), radius, extraTerrain);
                }
            }
            boolean hasActors = view.actors() != null && view.actors()
                .hasShadowCasters();
            if (hasActors) {
                if (actorCulling == null) actorCulling = new ActorCulling();
                actorCulling.prepare(renderer, pack, eye, frustum);
            }
            renderer.ipclassic$setup(ShadowRenderer.PROJECTION);
            try {
                GL11.glMatrixMode(GL11.GL_MODELVIEW);
                GL11.glPushMatrix();
                try {
                    GL11.glLoadMatrix(ShadowRenderer.MODELVIEW.get(matrix.clear()));
                    GL11.glEnable(GL11.GL_DEPTH_TEST);
                    GL11.glDepthFunc(GL11.GL_LEQUAL);
                    GL11.glDepthMask(true);
                    GL11.glDisable(GL11.GL_BLEND);
                    GL11.glDisable(GL11.GL_LIGHTING);
                    GL11.glEnable(GL11.GL_ALPHA_TEST);
                    GL11.glAlphaFunc(GL11.GL_GREATER, 0.1f);
                    GL11.glColor4f(1, 1, 1, 1);
                    var client = Minecraft.getMinecraft();
                    view.lightmap()
                        .bindShadow(client, view.dimension(), view.environment(), view.partialTicks());
                    OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
                    GL11.glEnable(GL11.GL_TEXTURE_2D);
                    client.getTextureManager()
                        .bindTexture(TextureMap.locationBlocksTexture);
                    if (pack.shouldRenderTerrain()) terrain(pipeline, frustum, 0);
                    if (hasActors) actors(pipeline, pack);
                    if (renderer.ipclassic$secondDepth()
                        .getAsBoolean()) {
                        renderer.ipclassic$targets()
                            .copyPreTranslucentDepth();
                    }
                    if (pack.shouldRenderTranslucent()) terrain(pipeline, frustum, 1);
                } finally {
                    GL11.glMatrixMode(GL11.GL_MODELVIEW);
                    GL11.glPopMatrix();
                }
                renderer.ipclassic$mipmaps();
            } finally {
                try {
                    pipeline.setPhase(phase);
                } finally {
                    try {
                        renderer.ipclassic$restore();
                    } finally {
                        var output = Minecraft.getMinecraft()
                            .getFramebuffer();
                        GL11.glViewport(0, 0, output.framebufferWidth, output.framebufferHeight);
                    }
                }
            }
            var composite = renderer.ipclassic$composite();
            if (composite != null) composite.renderAll();
            if (!reported) {
                reported = true;
                ImmersivePortals.LOG.info(
                    "Portal shadow map dimension={} size={} terrain={} translucent={} entities={} tiles={} depth={}",
                    view.dimension(),
                    pack.getResolution(),
                    pack.shouldRenderTerrain(),
                    pack.shouldRenderTranslucent(),
                    pack.shouldRenderEntities(),
                    pack.shouldRenderBlockEntities(),
                    renderer.ipclassic$targets()
                        .getDepthTexture()
                        .getTextureId());
            }
        } finally {
            extraTerrain.clear();
            ShadowRenderer.ACTIVE = false;
            ShadowRenderer.CURRENT_TARGETS = targets;
        }
    }

    private static Matrix4f projection(PackShadowDirectives pack) {
        if (pack.getFov() != null) return ShadowMatrices.createPerspectiveMatrix(pack.getFov());
        return ShadowMatrices.createOrthoMatrix(
            pack.getDistance(),
            pack.getNearPlane() < 0 ? -DHCompat.getRenderDistance() : pack.getNearPlane(),
            pack.getFarPlane() < 0 ? DHCompat.getRenderDistance() : pack.getFarPlane());
    }

    private static class Culling {

        private final BoxCuller range = new BoxCuller(0);
        private final BoxCuller voxels = new BoxCuller(0);
        private final Vector3f light = new Vector3f();
        private BoxCullingFrustum box;
        private AdvancedShadowCullingFrustum advanced;
        private SafeZoneCullingFrustum safe;
        private CullEverythingFrustum none;

        private boolean locate(AccessorPortalShadows renderer) {
            var celestial = renderer.ipclassic$celestial();
            if (celestial == null) return false;
            var position = celestial.getShadowLightPositionInWorldSpace();
            if (position == null) return false;
            light.set(position.x(), position.y(), position.z());
            float length = light.lengthSquared();
            if (!(length > 0) || !Float.isFinite(length)) {
                light.zero();
                return false;
            }
            light.normalize();
            return true;
        }

        private Vec3D direction(AccessorPortalShadows renderer) {
            if (light.lengthSquared() == 0 && !locate(renderer)) return null;
            return new Vec3D(light.x(), light.y(), light.z());
        }

        private Frustum prepare(AccessorPortalShadows renderer, PackShadowDirectives pack, Vec3D eye,
            float multiplier) {
            light.zero();
            var mode = renderer.ipclassic$culling();
            var environment = PortalShaderView.environment();
            int limit = environment == null ? Minecraft.getMinecraft().gameSettings.renderDistanceChunks * 16
                : environment.shaderDistance();
            boolean safeZone = mode == ShadowCullState.SAFE_ZONE;
            if (safeZone && multiplier < 0) multiplier = 1;
            double distance = pack.getDistance() * multiplier;
            if (mode == ShadowCullState.DISTANCE
                || mode == ShadowCullState.DEFAULT && renderer.ipclassic$voxelization()) {
                if (!(distance > 0) || distance > limit) return null;
                if (box == null) box = new BoxCullingFrustum(range);
                range.setMaxDistance(distance);
                box.setPosition(eye.x(), eye.y(), eye.z());
                return box;
            }
            if (multiplier < 0) distance = IrisVideoSettings.shadowDistance * 16;
            if (!safeZone && distance == 0 && limit > 0) {
                if (none == null) none = new CullEverythingFrustum();
                return none;
            }
            // DH's projection describes the main world. It cannot narrow a transformed portal's shadow volume.
            if (renderer.ipclassic$distantHorizons() && DHCompat.hasRenderingEnabled()) return null;
            if (!Double.isFinite(distance) || !locate(renderer)) return null;
            var state = RenderingState.INSTANCE;
            range.setMaxDistance(distance);
            if (safeZone) {
                if (safe == null) safe = new SafeZoneCullingFrustum();
                voxels.setMaxDistance(pack.getVoxelDistance() * multiplier);
                safe.init(state.getModelViewMatrix(), state.getProjectionMatrix(), light, voxels, range);
                safe.setPosition(eye.x(), eye.y(), eye.z());
                return safe;
            }
            if (advanced == null) advanced = new AdvancedShadowCullingFrustum();
            advanced
                .init(state.getModelViewMatrix(), state.getProjectionMatrix(), light, distance < limit ? range : null);
            advanced.setPosition(eye.x(), eye.y(), eye.z());
            return advanced;
        }
    }

    private static class ActorCulling implements PortalActors.ShadowFilter {

        private final BoxCuller tileRange = new BoxCuller(0);
        private Culling adjusted;
        private Frustum entities;
        private Vec3D eye;
        private boolean constrained;

        private void prepare(AccessorPortalShadows renderer, PackShadowDirectives pack, Vec3D eye, Frustum terrain) {
            this.eye = eye;
            float scale = pack.getEntityShadowDistanceMul();
            constrained = scale >= 0 && scale != 1 && Float.isFinite(scale);
            if (!constrained) {
                entities = terrain;
                return;
            }
            if (adjusted == null) adjusted = new Culling();
            float multiplier = pack.getDistanceRenderMul() * scale;
            entities = adjusted.prepare(renderer, pack, eye, multiplier);
            tileRange.setMaxDistance(pack.getDistance() * multiplier);
            tileRange.setPosition(eye.x(), eye.y(), eye.z());
        }

        @Override
        public boolean entity(Entity entity) {
            if (entities == null || entity.ignoreFrustumCheck) return true;
            var box = entity.boundingBox;
            return box != null && entities.testAab(
                (float) (box.minX - eye.x()),
                (float) (box.minY - eye.y()),
                (float) (box.minZ - eye.z()),
                (float) (box.maxX - eye.x()),
                (float) (box.maxY - eye.y()),
                (float) (box.maxZ - eye.z()));
        }

        @Override
        public boolean tile(double x, double y, double z) {
            if (!constrained) return true;
            float dx = (float) (x - eye.x());
            float dy = (float) (y - eye.y());
            float dz = (float) (z - eye.z());
            return !tileRange.isCulledViewRelative(dx - 1, dy - 1, dz - 1, dx + 1, dy + 1, dz + 1);
        }
    }

    private void terrain(WorldRenderingPipeline pipeline, Frustum frustum, int pass) {
        OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
        Minecraft.getMinecraft()
            .getTextureManager()
            .bindTexture(TextureMap.locationBlocksTexture);
        pipeline.setPhase(pass == 0 ? WorldRenderingPhase.TERRAIN_SOLID : WorldRenderingPhase.TERRAIN_TRANSLUCENT);
        pipeline.rebindCurrentPass();
        verifyTarget();
        var eye = view.camera()
            .eye();
        boolean sampling = pass == 0 && TRACE && sample();
        try {
            drawTerrain(view.shadowCasters(), frustum, eye, pass);
            if (!extraTerrain.isEmpty()) drawTerrain(extraTerrain, frustum, eye, pass);
            BatchStateGuard.beforeChange();
        } finally {
            if (sampling) GL15.glEndQuery(GL15.GL_SAMPLES_PASSED);
        }
    }

    private static void drawTerrain(List<PortalSectionMesh> meshes, Frustum frustum, Vec3D eye, int pass) {
        if (pass == 0) {
            PortalSectionMesh.drawOpaque(meshes, eye, frustum == null ? null : mesh -> mesh.castsShadow(frustum, eye));
            return;
        }
        for (var mesh : meshes) {
            if (!mesh.hasTranslucent()) continue;
            if (frustum == null || mesh.castsShadow(frustum, eye)) mesh.drawShadow(eye, pass);
        }
    }

    private void actors(WorldRenderingPipeline pipeline, PackShadowDirectives pack) {
        var actors = view.actors();
        if (pack.shouldRenderEntities() || pack.shouldRenderPlayer()) {
            pipeline.setPhase(WorldRenderingPhase.ENTITIES);
            pipeline.rebindCurrentPass();
            GbufferPrograms.setBlockEntityDefaults();
            // Match Angelica's entity bias. Drain queued model parts before restoring the terrain state.
            GL11.glPushAttrib(GL11.GL_POLYGON_BIT | GL11.GL_ENABLE_BIT);
            try {
                GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
                GL11.glPolygonOffset(1, 1);
                actors.shadowEntities(!pack.shouldRenderEntities(), GameModeUtil.isSpectator(), actorCulling);
            } finally {
                try {
                    BatchStateGuard.beforeChange();
                } finally {
                    GL11.glPopAttrib();
                }
            }
        }
        if (pack.shouldRenderBlockEntities() || pack.shouldRenderLightBlockEntities()) {
            pipeline.setPhase(WorldRenderingPhase.BLOCK_ENTITIES);
            pipeline.rebindCurrentPass();
            GbufferPrograms.setBlockEntityDefaults();
            actors.shadowTiles(!pack.shouldRenderBlockEntities(), actorCulling);
            BatchStateGuard.beforeChange();
        }
    }

    private void verifyTarget() {
        int fbo = GLSMFramebuffer.getDrawFramebuffer();
        var active = ShadowRenderer.CURRENT_TARGETS;
        int expected = active.getDepthTexture()
            .getTextureId();
        /*
         * Solid and translucent shadow passes can alternate framebuffers on the same depth texture.
         */
        boolean sameTarget = active == verifiedTargets && expected == verifiedDepth;
        if (sameTarget && fbo > 0) {
            if (verified == fbo) return;
            if (alternate == fbo) {
                alternate = verified;
                verified = fbo;
                return;
            }
        }
        int depth = fbo <= 0 ? -1
            : GLSMFramebuffer.glGetFramebufferAttachmentParameteri(
                GL30.GL_DRAW_FRAMEBUFFER,
                GL30.GL_DEPTH_ATTACHMENT,
                GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME);
        if (depth != expected || expected <= 0) throw new IllegalStateException(
            "Portal shadow target mismatch, expected depth " + expected + " but framebuffer " + fbo + " has " + depth);
        verifiedTargets = active;
        alternate = sameTarget ? verified : 0;
        verified = fbo;
        verifiedDepth = expected;
        if (TRACE) ImmersivePortals.LOG.info(
            "Portal shadow pass dimension={} fbo={} depth={} program={} casters={}",
            view.dimension(),
            fbo,
            depth,
            GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM),
            view.shadowCasters()
                .size() + extraTerrain.size());
    }

    /**
     * Debug only. Poll an asynchronous query so a log entry proves depth-tested fragments really passed.
     */
    private boolean sample() {
        if (sampleDelay != 0) {
            if (sampleDelay > 0) sampleDelay--;
            return false;
        }
        if (query != 0) {
            if (GL15.glGetQueryObjecti(query, GL15.GL_QUERY_RESULT_AVAILABLE) == 0) return false;
            int samples = GL15.glGetQueryObjecti(query, GL15.GL_QUERY_RESULT);
            GL15.glDeleteQueries(query);
            query = 0;
            ImmersivePortals.LOG.info("Portal shadow samples dimension={} passed={}", view.dimension(), samples);
            sampleDelay = samples > 0 ? -1 : 60;
            return false;
        }
        if (view.shadowCasters()
            .isEmpty() || GL15.glGetQueryi(GL15.GL_SAMPLES_PASSED, GL15.GL_CURRENT_QUERY) != 0) return false;
        query = GL15.glGenQueries();
        if (query == 0) return false;
        GL15.glBeginQuery(GL15.GL_SAMPLES_PASSED, query);
        return true;
    }

    public void reset() {
        if (query != 0) GL15.glDeleteQueries(query);
        verifiedTargets = null;
        query = verified = alternate = verifiedDepth = sampleDelay = 0;
        reported = false;
    }

    @Override
    public void close() {
        if (current != this) return;
        current = null;
        view = null;
        ShadowRenderer.ACTIVE = false;
        ShadowRenderer.CURRENT_TARGETS = targets;
        targets = null;
        ShadowRenderer.MODELVIEW.set(model);
        ShadowRenderer.PROJECTION.set(projection);
        ShadowRenderer.SHADOW_TERRAIN_RELAID = relaid;
        AccessorPortalShadows.ipclassic$angle(angle);
    }
}
