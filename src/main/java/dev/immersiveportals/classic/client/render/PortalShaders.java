package dev.immersiveportals.classic.client.render;

import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import net.coderbot.iris.Iris;
import net.coderbot.iris.layer.GbufferPrograms;
import net.coderbot.iris.pipeline.DeferredWorldRenderingPipeline;
import net.coderbot.iris.pipeline.WorldRenderingPhase;
import net.coderbot.iris.pipeline.WorldRenderingPipeline;
import net.coderbot.iris.rendertarget.IRenderTargetExt;
import net.coderbot.iris.uniforms.SystemTimeUniforms;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.EntityFX;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.shader.Framebuffer;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import com.gtnewhorizons.angelica.glsm.GLSMFramebuffer;
import com.gtnewhorizons.angelica.glsm.GLSMRasterizer;
import com.gtnewhorizons.angelica.glsm.hooks.BatchStateGuard;
import com.gtnewhorizons.angelica.rendering.ParticleRunSplitter;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.PortalTargeting;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.roxy.RoxyHierarchy;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.plan.ViewPlanner;
import dev.immersiveportals.classic.frameless.DoorTool;

public class PortalShaders implements AutoCloseable {

    private static final int DEFAULT_LIGHTING = PortalCompatibility.lightingFlags(false, true);
    private static int materialGeneration = -1;
    private static int mainLighting = DEFAULT_LIGHTING;
    private static ActorPass actorPass;
    private static ParticlePass particlePass;

    private interface ActorPass {

        void blockEntities(Runnable draw);
    }

    private interface ParticlePass {

        void batch(EntityFX particle, PortalCamera camera, boolean batched);
    }

    private final boolean primary;
    private final PortalStencil stencil = new PortalStencil();
    private final DoubleBuffer clip = BufferUtils.createDoubleBuffer(4);
    private final DoubleBuffer foregroundClip = BufferUtils.createDoubleBuffer(4);
    private final DoubleBuffer foregroundEquation = BufferUtils.createDoubleBuffer(4);
    private final Set<Integer> verifiedTargets = new HashSet<>();
    private int generation = -1;
    private int depthVersion = -1;
    private int depthTexture = -1;
    private int preparedFrame = -1;
    private boolean unsupported;
    private boolean reported;
    private boolean drawing;

    public PortalShaders() {
        this(true);
    }

    public PortalShaders(boolean primary) {
        this.primary = primary;
    }

    /**
     * Sampled once per render hook to keep mesh cache lookups independent of Iris.
     */
    public static int materialGeneration() {
        return materialGeneration;
    }

    protected static int mainLighting() {
        return mainLighting;
    }

    private void clearMaterials() {
        if (!primary) return;
        materialGeneration = -1;
        mainLighting = DEFAULT_LIGHTING;
    }

    /**
     * Follow the host's distinct block entity pass for TESRs inside an active portal view.
     */
    public static void drawBlockEntities(Runnable draw) {
        var pass = actorPass;
        if (pass == null) draw.run();
        else pass.blockEntities(draw);
    }

    public static void particleBatch(EntityFX particle, PortalCamera camera, boolean batched) {
        var pass = particlePass;
        if (pass != null) pass.batch(particle, camera, batched);
    }

    public boolean active() {
        if (drawing) return false;
        if (!PortalConfig.renderPortals || !PortalConfig.shaderPortals || !Mods.Angelica.isModLoaded()) {
            clearMaterials();
            if (preparedFrame >= 0) close();
            return false;
        }
        return activePipeline();
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private boolean activePipeline() {
        try {
            int current = Integration.generation();
            if (generation != current) {
                close();
                generation = current;
            }
            boolean active = !unsupported && Integration.active();
            // A pipeline transfer changes the host's reload counter but keeps the block material map.
            if (primary) {
                materialGeneration = active ? Integration.materialVersion() : -1;
                mainLighting = active && Mods.angelicaRenderer() ? PortalCompatibility.mainLighting()
                    : DEFAULT_LIGHTING;
            }
            return active;
        } catch (LinkageError failure) {
            disable(failure);
            return false;
        }
    }

    public void disable(Throwable failure) {
        if (!unsupported) {
            unsupported = true;
            clearMaterials();
            stencil.close();
            preparedFrame = -1;
            ImmersivePortals.LOG.warn("Using independent portal targets on this renderer", failure);
        }
    }

    public boolean prepare(Minecraft client, List<PortalStencil.Opening> openings) {
        preparedFrame = -1;
        if (!active()) return false;
        return preparePipeline(client, openings);
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private boolean preparePipeline(Minecraft client, List<PortalStencil.Opening> openings) {
        try (Integration pass = new Integration(this)) {
            var framebuffer = client.getFramebuffer();
            pass.enter(framebuffer, false, null);
            if (!pass.sharedDepth() || !stencil.prepare(framebuffer, openings)) return false;
            preparedFrame = pass.frame();
            return true;
        }
    }

    public void draw(Minecraft client, PortalSurface surface, float partialTicks, Runnable solid, Runnable actors) {
        draw(client, surface, partialTicks, solid, actors, null);
    }

    public void draw(Minecraft client, PortalSurface surface, float partialTicks, Runnable solid, Runnable actors,
        Runnable particles) {
        drawLayer(client, surface, partialTicks, solid, actors, particles, null, false, null);
    }

    public void drawSlice(Minecraft client, float partialTicks, Runnable position, Runnable actors, boolean translucent,
        DoubleBuffer sidePlanes) {
        drawLayer(client, null, partialTicks, position, actors, null, null, translucent, sidePlanes);
    }

    public void selectOutput(Framebuffer framebuffer, PortalSurface surface) {
        stencil.selectOutput(framebuffer, surface);
    }

    /**
     * Called after deferred lighting and the solid hand, before source-world translucent terrain.
     */
    public void drawTranslucent(Minecraft client, PortalSurface surface, float partialTicks, Runnable terrain,
        Runnable actors, PortalWeather weather, boolean hasTranslucentTerrain) {
        boolean foreground = hasTranslucentTerrain && surface != null && stencil.hasChildren(surface);
        drawLayer(
            client,
            surface,
            partialTicks,
            terrain,
            actors,
            null,
            weather,
            true,
            foreground ? foregroundClip : null);
    }

    private void drawLayer(Minecraft client, PortalSurface surface, float partialTicks, Runnable terrain,
        Runnable actors, Runnable particles, PortalWeather weather, boolean translucent, DoubleBuffer sidePlanes) {
        if (!active()) throw new IllegalStateException("Iris world geometry pass is no longer active");
        drawPipeline(client, surface, partialTicks, terrain, actors, particles, weather, translucent, sidePlanes, null);
    }

    protected void drawDistant(Minecraft client, float partialTicks, Runnable terrain, boolean translucent,
        PortalStencil.Landing landing) {
        if (!active()) return;
        drawPipeline(client, null, partialTicks, terrain, null, null, null, translucent, null, landing);
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private void drawPipeline(Minecraft client, PortalSurface surface, float partialTicks, Runnable terrain,
        Runnable actors, Runnable particles, PortalWeather weather, boolean translucent, DoubleBuffer sidePlanes,
        PortalStencil.Landing landing) {
        try (Integration pass = new Integration(this)) {
            var framebuffer = client.getFramebuffer();
            pass.enter(framebuffer, true, sidePlanes);
            if (landing != null && !translucent && pass.sharedDepth()) landing.prepare(RoxyHierarchy.depthTexture());
            if (surface != null) {
                if (preparedFrame != pass.frame()) throw new IllegalStateException("Expired portal stencil");
                stencil.select(framebuffer, surface, translucent);
            }
            GL11.glColorMask(true, true, true, true);
            GL11.glDepthFunc(GL11.GL_LEQUAL);
            GL11.glDepthMask(!translucent);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glEnable(GL11.GL_CULL_FACE);
            GL11.glCullFace(GL11.GL_BACK);
            GL11.glEnable(GL11.GL_ALPHA_TEST);
            GL11.glAlphaFunc(GL11.GL_GREATER, 0.1f);
            if (translucent) {
                GL11.glEnable(GL11.GL_BLEND);
                OpenGlHelper.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ZERO);
            } else GL11.glDisable(GL11.GL_BLEND);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glShadeModel(GL11.GL_SMOOTH);
            client.entityRenderer.enableLightmap(partialTicks);
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            client.getTextureManager()
                .bindTexture(TextureMap.locationBlocksTexture);
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glColor4f(1, 1, 1, 1);
            pass.terrain(translucent, surface != null);
            try {
                if (landing != null && pass.sharedDepth()) landing.select();
                terrain.run();
                if (surface != null && sidePlanes != null) pass.foreground(surface, terrain);
                if (actors != null) pass.actors(actors, translucent, surface != null);
                if (particles != null) pass.particles(particles, surface != null);
                if (weather != null) pass.weather(client, weather, partialTicks, surface != null);
            } finally {
                GL11.glDisable(GL11.GL_CLIP_PLANE1);
                GL11.glDisable(GL11.GL_CLIP_PLANE2);
                GL11.glDisable(GL11.GL_CLIP_PLANE3);
                GL11.glDisable(GL11.GL_CLIP_PLANE4);
                PortalCurveClip.finishLayer();
            }
            if (!reported && surface != null) {
                ImmersivePortals.LOG.info("Portal terrain is rendering in the active Angelica G-buffer");
                reported = true;
            }
        }
    }

    /**
     * The final color target retains the geometry depth and the aperture IDs. Draw guides here so the shader pack
     * cannot interpret them as lit surfaces, and keep the same non-oblique projection as the depth producer.
     */
    @Optional.Method(modid = Mods.Id.ANGELICA)
    public void overlays(Minecraft client, PortalSurface surface, ViewPlanner.Node node, PortalCamera camera,
        int dimension, float partialTicks, FloatBuffer matrix, DoubleBuffer plane) {
        overlays(client, surface, node, camera, dimension, partialTicks, List.of(), false, matrix, plane);
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    protected void overlays(Minecraft client, PortalSurface surface, ViewPlanner.Node node, PortalCamera camera,
        int dimension, float partialTicks, List<PortalSectionMesh> meshes, boolean crossing, FloatBuffer matrix,
        DoubleBuffer plane) {
        if (!PortalRenderer.glassActive()) {
            if (crossing) return;
            if (node.children()
                .isEmpty() && !PortalTargeting.intercepts()
                && !FormationEffects.visible()
                && (!PortalConfig.editorPreview
                    || client.currentScreen == null && DoorTool.held(client.thePlayer) == null))
                return;
        }
        var target = client.getFramebuffer();
        if (surface != null
            && (preparedFrame != SystemTimeUniforms.COUNTER.getAsInt() || !(target instanceof IRenderTargetExt depth)
                || depthVersion != depth.iris$getDepthBufferVersion()
                || depthTexture != depth.iris$getDepthTextureId()))
            return;
        BatchStateGuard.beforeChange();
        try (var ignored = new PortalRenderState(clip, null)) {
            target.bindFramebuffer(true);
            if (surface != null) stencil.select(target, surface, true);
            else GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GL11.glColorMask(true, true, true, true);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthFunc(GL11.GL_LEQUAL);
            GL11.glDepthMask(false);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_FOG);
            OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
            if (crossing) camera.applySky(matrix);
            else camera.applyTerrain(matrix, plane, node.portal());
            try {
                if (!crossing) {
                    try (var curve = PortalCurveClip.enter(node.portal(), camera.eye(), false)) {
                        PortalTargeting.drawOutline(node, camera.eye());
                    }
                }
                PortalRenderer.renderOverlays(client, node, camera, dimension, partialTicks, true, meshes, crossing);
            } finally {
                BatchStateGuard.beforeChange();
            }
        }
    }

    @Override
    public void close() {
        clearMaterials();
        stencil.close();
        preparedFrame = depthTexture = depthVersion = -1;
        verifiedTargets.clear();
        unsupported = false;
        reported = false;
    }

    private static class Integration implements AutoCloseable, ActorPass, ParticlePass {

        private final PortalShaders owner;
        private final WorldRenderingPipeline pipeline;
        private final WorldRenderingPhase phase;
        private PortalRenderState state;
        private boolean entered;
        private boolean suspended;
        private boolean maskedActors;
        private boolean maskedParticles;
        private boolean translucentParticles;

        private static int materialVersion() {
            return Iris.getShaderPackLoadId();
        }

        private static int generation() {
            return Iris.getPipelineManager()
                .getVersionCounterForSodiumShaderReload();
        }

        private static boolean active() {
            if (!IrisApi.getInstance()
                .isShaderPackInUse() || IrisApi.getInstance()
                    .isRenderingShadowPass())
                return false;
            return Iris.getPipelineManager()
                .getPipelineNullable() instanceof DeferredWorldRenderingPipeline deferred
                && deferred.shouldOverrideShaders()
                && GbufferPrograms.getOverridePhase() == null
                && !GLSMRasterizer.anyClipPlaneEnabled()
                && !BatchStateGuard.isSuspended();
        }

        private Integration(PortalShaders owner) {
            this.owner = owner;
            pipeline = Iris.getPipelineManager()
                .getPipelineNullable();
            phase = pipeline.getPhase();
        }

        private int frame() {
            return SystemTimeUniforms.COUNTER.getAsInt();
        }

        // Entry itself can fail after detaching Iris, so only mutate state inside the caller's resource scope.
        private void enter(Framebuffer framebuffer, boolean geometry, DoubleBuffer sidePlanes) {
            owner.drawing = true;
            BatchStateGuard.beforeChange();
            entered = true;
            suspended = true;
            pipeline.getRenderTargetStateListener()
                .setIsMainBound(false);
            state = new PortalRenderState(geometry ? owner.clip : null, sidePlanes);
            GLSMFramebuffer.glBindFramebuffer(GL30.GL_FRAMEBUFFER, framebuffer.framebufferObject);
            var target = (IRenderTargetExt) framebuffer;
            if (owner.depthVersion != target.iris$getDepthBufferVersion()
                || owner.depthTexture != target.iris$getDepthTextureId()) {
                owner.stencil.close();
                owner.depthVersion = target.iris$getDepthBufferVersion();
                owner.depthTexture = target.iris$getDepthTextureId();
                owner.preparedFrame = -1;
                owner.verifiedTargets.clear();
            }
        }

        private boolean sharedDepth() {
            int draw = GLSMFramebuffer.getDrawFramebuffer();
            if (draw <= 0 || owner.depthTexture <= 0) return false;
            if (owner.verifiedTargets.contains(draw)) return true;
            if (!sharesTexture(GL30.GL_DEPTH_ATTACHMENT) || !sharesTexture(GL30.GL_STENCIL_ATTACHMENT)) return false;
            owner.verifiedTargets.add(draw);
            return true;
        }

        private boolean sharesTexture(int attachment) {
            return GLSMFramebuffer.glGetFramebufferAttachmentParameteri(
                GL30.GL_DRAW_FRAMEBUFFER,
                attachment,
                GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) == GL11.GL_TEXTURE
                && GLSMFramebuffer.glGetFramebufferAttachmentParameteri(
                    GL30.GL_DRAW_FRAMEBUFFER,
                    attachment,
                    GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME) == owner.depthTexture;
        }

        private void select(WorldRenderingPhase next, boolean masked) {
            pipeline.setPhase(next);
            pipeline.rebindCurrentPass();
            if (masked && !sharedDepth()) throw new IllegalStateException("Iris pass has a different depth attachment");
        }

        private void terrain(boolean translucent, boolean masked) {
            suspended = false;
            pipeline.getRenderTargetStateListener()
                .setIsMainBound(true);
            select(translucent ? WorldRenderingPhase.TERRAIN_TRANSLUCENT : WorldRenderingPhase.TERRAIN_SOLID, masked);
        }

        private void foreground(PortalSurface surface, Runnable terrain) {
            BatchStateGuard.beforeChange();
            owner.stencil.drawForeground(surface, owner.foregroundEquation, terrain);
        }

        private void actors(Runnable actors, boolean translucent, boolean masked) {
            BatchStateGuard.beforeChange();
            Boolean previous = GbufferPrograms.beginTranslucencyDeclaration(translucent);
            var prior = actorPass;
            try {
                select(WorldRenderingPhase.ENTITIES, masked);
                GbufferPrograms.setBlockEntityDefaults();
                maskedActors = masked;
                actorPass = this;
                actors.run();
            } finally {
                actorPass = prior;
                try {
                    BatchStateGuard.beforeChange();
                } finally {
                    GbufferPrograms.endTranslucencyDeclaration(previous);
                }
            }
        }

        private void weather(Minecraft client, PortalWeather weather, float partialTicks, boolean masked) {
            if (!pipeline.shouldRenderWeather()) return;
            BatchStateGuard.beforeChange();
            select(WorldRenderingPhase.RAIN_SNOW, masked);
            GbufferPrograms.setBlockEntityDefaults();
            weather.draw(client, partialTicks, pipeline.shouldWriteRainAndSnowToDepthBuffer());
        }

        private void particles(Runnable draw, boolean masked) {
            BatchStateGuard.beforeChange();
            int depth = GbufferPrograms.beginParticles();
            var previous = particlePass;
            try {
                select(WorldRenderingPhase.PARTICLES, masked);
                GbufferPrograms.setBlockEntityDefaults();
                maskedParticles = masked;
                particlePass = Mods.angelicaRenderer() ? this : null;
                draw.run();
            } finally {
                particlePass = previous;
                try {
                    BatchStateGuard.beforeChange();
                } finally {
                    GbufferPrograms.endParticles(depth);
                }
            }
        }

        @Override
        public void batch(EntityFX particle, PortalCamera camera, boolean batched) {
            // Layer three owns its tessellator. All other layers share a batch and a portal-facing normal.
            boolean translucent = batched && ParticleRunSplitter.isTranslucent(particle);
            if (translucent == translucentParticles) return;
            var buffer = Tessellator.instance;
            if (batched) buffer.draw();
            try {
                BatchStateGuard.beforeChange();
                GbufferPrograms.setTranslucencyDeclaration(translucent);
                select(WorldRenderingPhase.PARTICLES, maskedParticles);
                translucentParticles = translucent;
            } finally {
                if (batched) {
                    var forward = camera.forward();
                    buffer.startDrawingQuads();
                    buffer.setNormal((float) -forward.x(), (float) -forward.y(), (float) -forward.z());
                }
            }
        }

        @Override
        public void blockEntities(Runnable draw) {
            BatchStateGuard.beforeChange();
            try {
                select(WorldRenderingPhase.BLOCK_ENTITIES, maskedActors);
                GbufferPrograms.setBlockEntityDefaults();
                draw.run();
            } finally {
                BatchStateGuard.beforeChange();
                select(WorldRenderingPhase.ENTITIES, maskedActors);
            }
        }

        private void detach() {
            try {
                BatchStateGuard.beforeChange();
            } finally {
                if (!suspended) pipeline.getRenderTargetStateListener()
                    .setIsMainBound(false);
            }
        }

        @Override
        public void close() {
            try {
                if (!entered) return;
                try (PortalRenderState ignored = state) {
                    detach();
                } finally {
                    try {
                        pipeline.getRenderTargetStateListener()
                            .setIsMainBound(true);
                        pipeline.setPhase(phase);
                        pipeline.rebindCurrentPass();
                    } finally {
                        if (state != null) state.restoreReadFramebuffer();
                    }
                }
            } finally {
                owner.drawing = false;
            }
        }
    }
}
