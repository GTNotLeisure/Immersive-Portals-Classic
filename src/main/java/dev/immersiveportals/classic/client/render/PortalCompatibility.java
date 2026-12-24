package dev.immersiveportals.classic.client.render;

import java.util.function.Predicate;

import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.pipeline.HandRenderer;
import net.coderbot.iris.uniforms.CapturedRenderingState;
import net.irisshaders.iris.api.v0.IrisApi;
import net.minecraft.block.Block;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.world.IBlockAccess;

import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizon.gtnhlib.client.renderer.vao.IVertexArrayObject;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizons.angelica.config.AngelicaConfig;
import com.gtnewhorizons.angelica.glsm.backend.BackendManager;
import com.gtnewhorizons.angelica.glsm.backend.Lwjgl2GLRenderBackend;
import com.gtnewhorizons.angelica.lwjgl3.Lwjgl3GLRenderBackend;
import com.gtnewhorizons.angelica.mixins.interfaces.IPatchedTextureAtlasSprite;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import com.gtnewhorizons.angelica.rendering.tesr.EntityShadowReplay;
import com.gtnewhorizons.angelica.utils.AnimationsRenderUtils;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.mixins.late.AccessorPortalSprites;
import jss.notfine.core.Settings;
import jss.notfine.core.SettingsManager;

public class PortalCompatibility {

    private static final SpriteCapture NO_CAPTURE = new SpriteCapture() {};
    private static boolean directLightingUnavailable;
    private static boolean skyOptionsUnavailable;
    private static boolean weatherOptionsUnavailable;
    private static boolean tileOptionsUnavailable;
    private static final int DIRECTIONAL = 1;
    private static final int SEPARATE_AO = 2;
    private static Lighting lighting;

    private PortalCompatibility() {}

    public static boolean renderingShadows() {
        return Mods.Angelica.isModLoaded() && shaderShadowPass();
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    protected static void skipActorReplay() {
        /*
         * A replay bypasses RenderManager and would draw the uncropped caster in the color pass.
         */
        EntityShadowReplay.rejectForeignDraw();
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean shaderShadowPass() {
        return IrisApi.getInstance()
            .isRenderingShadowPass();
    }

    /**
     * Angelica puts the solid and translucent hands in a narrow interval of normalized device depth.
     */
    public static float handDepth() {
        return Mods.Angelica.isModLoaded() ? shaderHandDepth() : -1;
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static float shaderHandDepth() {
        return IrisApi.getInstance()
            .isShaderPackInUse() ? HandRenderer.DEPTH : -1;
    }

    public static boolean supportsOcclusionQueries() {
        return !Mods.Angelica.atLeast("2.2.0") || openGlBackend();
    }

    public static boolean angelicaOpenGl() {
        return Mods.Angelica.atLeast("2.2.0") && openGlBackend();
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean openGlBackend() {
        var backend = BackendManager.RENDER_BACKEND;
        if (!Mods.Angelica.atLeast("2.2.57")) return !backend.isSDLGPU();
        return backend instanceof Lwjgl2GLRenderBackend || backend instanceof Lwjgl3GLRenderBackend;
    }

    public static boolean celestialBodies(boolean stars) {
        if (skyOptionsUnavailable || !Mods.angelicaRenderer()) return true;
        try {
            return skyEnabled(stars);
        } catch (LinkageError failure) {
            skyOptionsUnavailable = true;
            return true;
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean skyEnabled(boolean stars) {
        return !AngelicaConfig.enableNotFineFeatures
            || Boolean.TRUE.equals((stars ? Settings.MODE_STARS : Settings.MODE_SUN_MOON).option.getStore());
    }

    public static int weatherDistance(int limit) {
        if (weatherOptionsUnavailable || !Mods.angelicaRenderer()) return limit;
        try {
            return downfallDistance(limit);
        } catch (LinkageError failure) {
            weatherOptionsUnavailable = true;
            return limit;
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static int downfallDistance(int limit) {
        return AngelicaConfig.enableNotFineFeatures || AngelicaConfig.enableInstancedWeather
            ? Math.min(limit, SettingsManager.downfallDistance)
            : limit;
    }

    public static boolean sortTranslucentTiles() {
        if (tileOptionsUnavailable || !Mods.angelicaRenderer()) return false;
        try {
            return translucencySorting();
        } catch (LinkageError failure) {
            tileOptionsUnavailable = true;
            return false;
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static boolean translucencySorting() {
        return ClientProxy.options().performance.translucencySorting;
    }

    public static SpriteCapture captureSprites() {
        return Mods.Angelica.atLeast("2.2.22") ? angelicaSprites() : NO_CAPTURE;
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static SpriteCapture angelicaSprites() {
        return new AngelicaIntegration();
    }

    public interface Materials {

        VertexFormat format();

        default int overridePass(Block block) {
            return -1;
        }

        void write(DirectTessellator tess, int first, Block block, IBlockAccess blocks, int x, int y, int z);

        default void writePart(DirectTessellator tess, int first, Block block, int metadata, int x, int y, int z) {
            writeDistant(tess, first, block, metadata);
        }

        void writeDistant(DirectTessellator tess, int first, Block block, int metadata);
    }

    protected static boolean canRenderInPass(Block block, int pass, Materials materials) {
        int override = materials == null ? -1 : materials.overridePass(block);
        return override < 0 ? block.canRenderInPass(pass) : pass == override;
    }

    // A non-negative generation can only be published by the active shader pipeline.
    @Optional.Method(modid = Mods.Id.ANGELICA)
    public static Materials materials() {
        return new PortalMaterialFormat();
    }

    protected static boolean directionalShading() {
        return (bakedLighting() & DIRECTIONAL) != 0;
    }

    protected static boolean separateAo() {
        return (bakedLighting() & SEPARATE_AO) != 0;
    }

    protected static int lightingFlags(boolean separate, boolean diffuse) {
        return (separate ? SEPARATE_AO : 0) | (diffuse ? DIRECTIONAL : 0);
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    protected static int mainLighting() {
        var host = BlockRenderingSettings.INSTANCE;
        return lightingFlags(host.shouldUseSeparateAo(), !host.shouldDisableDirectionalShading());
    }

    protected static int bakedLighting() {
        var current = lighting;
        if (current != null && current.thread == Thread.currentThread()) return current.flags;
        return PortalShaders.mainLighting();
    }

    protected static class Lighting implements AutoCloseable {

        private final Thread thread = Thread.currentThread();
        private final Lighting previous = lighting;
        private final int flags;

        protected Lighting(int flags) {
            this.flags = flags;
            lighting = this;
        }

        @Override
        public void close() {
            lighting = previous;
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    public static void drawMaterials(IVertexArrayObject geometry) {
        PortalMaterialFormat.draw(geometry);
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    protected static void drawMaterials(IVertexArrayObject geometry, int count) {
        PortalMaterialFormat.draw(geometry, count);
    }

    protected static DirectTessellator startBlockCapture(VertexFormat format) {
        if (!directLightingUnavailable && Mods.angelicaRenderer()) {
            try {
                return PortalBlockLighting.startCapture(format);
            } catch (LinkageError failure) {
                directLightingUnavailable = true;
                ImmersivePortals.LOG.warn("Keeping vanilla portal block lighting on this renderer", failure);
            }
        }
        return TessellatorManager.startCapturingDirect(format);
    }

    public static RenderBlocks blockRenderer(IBlockAccess blocks, DirectTessellator tess, int x, int y, int z) {
        if (!directLightingUnavailable && Mods.angelicaRenderer()) {
            try {
                return PortalBlockLighting.renderer(blocks, tess, x, y, z);
            } catch (LinkageError failure) {
                directLightingUnavailable = true;
                ImmersivePortals.LOG.warn("Keeping vanilla portal block lighting on this renderer", failure);
            }
        }
        return new RenderBlocks(blocks);
    }

    public static void releaseRenderer(RenderBlocks renderer) {
        if (!directLightingUnavailable && Mods.angelicaRenderer()) PortalBlockLighting.release(renderer);
    }

    public static void staticTile(PortalStaticTile tile, Vec3D eye) {
        if (PortalShaders.materialGeneration() >= 0 && Mods.angelicaRenderer()) drawTileMaterial(tile, eye);
        else tile.draw(eye);
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    public static boolean castsTileShadow(Block block, double distanceSquared) {
        if (!AngelicaConfig.cullShadowTileEntities) return true;
        double limit = AngelicaConfig.shadowTileEntityMaxDistance;
        return distanceSquared < limit * limit
            && (!AngelicaConfig.shadowSkipInMeshTileEntities || block == null || block.getRenderType() == -1);
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static void drawTileMaterial(PortalStaticTile tile, Vec3D eye) {
        // A static snapshot has no dispatcher call to install the pack's block entity ID.
        var state = CapturedRenderingState.INSTANCE;
        state.pushCurrentBlockEntity();
        try {
            state.setCurrentBlockEntity(tile.block(), tile.metadata());
            tile.draw(eye);
        } finally {
            state.popCurrentBlockEntity();
        }
    }

    public interface SpriteCapture extends AutoCloseable {

        public default void markUsed() {}

        public default void markUsed(Predicate<Object> first) {
            markUsed();
        }

        @Override
        public default void close() {}
    }

    private static class AngelicaIntegration implements SpriteCapture {

        private static final IPatchedTextureAtlasSprite[] EMPTY = {};
        private AnimationsRenderUtils.SpriteCapture sprites = AnimationsRenderUtils.captureSprites();
        private IPatchedTextureAtlasSprite[] visible;

        @Override
        public void markUsed() {
            markUsed(null);
        }

        @Override
        public void markUsed(Predicate<Object> first) {
            if (visible == null) sprites.markUsed();
            else for (var sprite : visible) {
                if (first == null || first.test(sprite)) sprite.angelica$markNeedsAnimationUpdate();
            }
        }

        @Override
        public void close() {
            if (sprites == null) return;
            sprites.close();
            /*
             * Let Angelica propagate nested captures first. A finished mesh has immutable visibility.
             */
            if (Mods.angelicaRenderer() && (Object) sprites instanceof AccessorPortalSprites capture) {
                visible = capture.ipclassic$sprites()
                    .toArray(EMPTY);
                sprites = null;
            }
        }
    }
}
