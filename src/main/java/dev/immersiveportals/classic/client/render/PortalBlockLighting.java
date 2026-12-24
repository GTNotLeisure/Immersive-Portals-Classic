package dev.immersiveportals.classic.client.render;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import org.embeddedt.embeddium.api.util.ColorABGR;
import org.embeddedt.embeddium.impl.model.light.LightPipeline;
import org.embeddedt.embeddium.impl.model.light.data.LightDataAccess;
import org.embeddedt.embeddium.impl.model.light.data.QuadLightData;
import org.embeddedt.embeddium.impl.model.light.flat.FlatLightPipeline;
import org.embeddedt.embeddium.impl.model.light.smooth.SmoothLightPipeline;
import org.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFacing;
import org.embeddedt.embeddium.impl.model.quad.properties.ModelQuadFlags;
import org.embeddedt.embeddium.impl.render.chunk.ChunkColorWriter;
import org.embeddedt.embeddium.impl.render.chunk.vertex.format.ChunkVertexEncoder;
import org.embeddedt.embeddium.impl.util.QuadUtil;

import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizons.angelica.api.ExtCeleritasRenderBlocks;
import com.gtnewhorizons.angelica.api.ExtQuadLightData;
import com.gtnewhorizons.angelica.api.TintRegistry;
import com.gtnewhorizons.angelica.dynamiclights.DynamicLights;
import com.gtnewhorizons.angelica.dynamiclights.IDynamicLightSource;
import com.gtnewhorizons.angelica.proxy.ClientProxy;
import com.gtnewhorizons.angelica.rendering.StateAwareTessellator;
import com.gtnewhorizons.angelica.rendering.celeritas.VertexArrayQuadView;
import com.gtnewhorizons.angelica.rendering.celeritas.light.LightDataCache;
import com.gtnewhorizons.angelica.rendering.celeritas.light.VanillaDiffuseProvider;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.client.RemoteBlocks;
import dev.immersiveportals.classic.client.SceneLights;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.mixins.early.AccessorPortalTessellator;

public class PortalBlockLighting {

    private static final ThreadLocal<PortalBlockLighting> IDLE = new ThreadLocal<>();
    private final ChunkVertexEncoder.Vertex[] vertices = ChunkVertexEncoder.Vertex.uninitializedQuad();
    private final VertexArrayQuadView face = new VertexArrayQuadView(vertices);
    private final QuadLightData light = new QuadLightData();
    private final LightDataCache worldCache;
    private final SmoothLightPipeline smooth;
    private final FlatLightPipeline flat;
    private final ChunkColorWriter color;
    private final boolean diffuse;
    private final float[] fluidPositions = new float[12];
    private final float[] tint = light instanceof ExtQuadLightData ? new float[3] : null;
    private int skylightSubtracted;

    public PortalBlockLighting(LightDataAccess cache, boolean separate, boolean diffuse) {
        worldCache = cache instanceof LightDataCache live ? live : null;
        smooth = new SmoothLightPipeline(cache, VanillaDiffuseProvider.INSTANCE, true);
        flat = new FlatLightPipeline(cache, VanillaDiffuseProvider.INSTANCE, true);
        color = separate ? ChunkColorWriter.SEPARATE_AO : ChunkColorWriter.EMBEDDIUM;
        this.diffuse = diffuse;
    }

    @SuppressWarnings("deprecation")
    @Optional.Method(modid = Mods.Id.ANGELICA)
    protected static DirectTessellator startCapture(VertexFormat format) {
        if (!ExtCeleritasRenderBlocks.class.isAssignableFrom(RenderBlocks.class)
            || !StateAwareTessellator.class.isAssignableFrom(DirectTessellator.class))
            return TessellatorManager.startCapturingDirect(format);
        if (!ClientProxy.options().quality.useCeleritasSmoothLighting && !PortalCompatibility.separateAo()
            && PortalShaders.materialGeneration() < 0) return TessellatorManager.startCapturingDirect(format);
        var capture = TessellatorManager.getDirectCaptureDepth() == 0 ? Capture.SHARED
            : new Capture(TessellatorManager.DEFAULT_BUFFER_SIZE);
        TessellatorManager.startCapturingDirect(capture);
        try {
            capture.setVertexFormat(format);
            return capture;
        } catch (RuntimeException | Error failure) {
            TessellatorManager.stopCapturingDirect();
            throw failure;
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    public static RenderBlocks renderer(IBlockAccess blocks, DirectTessellator tess, int x, int y, int z) {
        if (!ExtCeleritasRenderBlocks.class.isAssignableFrom(RenderBlocks.class)) return new RenderBlocks(blocks);
        return new Renderer(blocks, tess, x, y, z);
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    public static void release(RenderBlocks renderer) {
        if (!(renderer instanceof Renderer capture) || capture.lighting == null) return;
        var lighting = capture.lighting;
        capture.lighting = null;
        /*
         * The colored light extension takes its own reference to the block access in reset().
         */
        lighting.worldCache.setWorld(null);
        lighting.worldCache.reset(0, 0, 0);
        IDLE.set(lighting);
    }

    /**
     * Both portal formats start with position, color, UV, light and normal. Leave custom attributes intact.
     */
    public void apply(ByteBuffer data, int first, int end, int stride, int x, int y, int z, boolean shade) {
        apply(data, first, end, stride, x, y, z, shade, true, false, null);
    }

    private void apply(ByteBuffer data, int first, int end, int stride, int x, int y, int z, boolean shade,
        boolean forceAo, boolean fluid, Capture capture) {
        LightPipeline pipeline = shade ? smooth : flat;
        ModelQuadFacing fluidFace = null;
        for (int i = first; i + 4 <= end; i += 4) {
            int state = capture == null ? 0 : capture.quadState(i);
            boolean ao = forceAo || (state & StateAwareTessellator.RENDERED_WITH_VANILLA_AO) != 0;
            boolean relight = ao || fluid;
            if (!relight && diffuse) continue;
            boolean reversed = fluidFace != null;
            for (int j = 0; j < 4; j++) {
                var vertex = vertices[j];
                int start = (i + j) * stride;
                vertex.x = data.getFloat(start);
                vertex.y = data.getFloat(start + 4);
                vertex.z = data.getFloat(start + 8);
                vertex.color = data.getInt(start + 12);
                if (relight) vertex.vanillaNormal = data.getInt(start + 28);
                if (reversed) {
                    int source = ((4 - j) & 3) * 3;
                    reversed = vertex.x == fluidPositions[source] && vertex.y == fluidPositions[source + 1]
                        && vertex.z == fluidPositions[source + 2];
                }
            }
            int normal = QuadUtil.calculateNormal(vertices);
            face.setup(
                normal,
                x & 15,
                y & 15,
                z & 15,
                fluid ? ModelQuadFlags.IS_VANILLA_SHADED : 0,
                reversed ? fluidFace : null);
            if (relight) {
                boolean directional = diffuse && (!ao || (state & StateAwareTessellator.NO_DIRECTIONAL_SHADING) == 0);
                pipeline.calculate(face, x, y, z, light, face.getCullFace(), face.getLightFace(), directional, true);
            }
            float inverse = !ao && !diffuse ? VanillaDiffuseProvider.INSTANCE.getInverseDiffuse(face.getNormalFace())
                : 1;
            if (!relight && inverse == 1) continue;
            if (fluid && !reversed) fluidFace = face.getLightFace();
            for (int j = 0; j < 4; j++) {
                int start = (i + j) * stride;
                var vertex = vertices[j];
                if (ao) data.putInt(start + 12, color.writeColor(vertex.color, light.br[j]));
                else if (inverse != 1)
                    data.putInt(start + 12, VanillaDiffuseProvider.multiplyColor(vertex.color, inverse));
                if (relight) data.putInt(start + 24, light.lm[j]);
                if (fluid && !reversed) {
                    fluidPositions[j * 3] = vertex.x;
                    fluidPositions[j * 3 + 1] = vertex.y;
                    fluidPositions[j * 3 + 2] = vertex.z;
                }
            }
            if (tint != null && relight) tint(data, i * stride, stride);
        }
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private void tint(ByteBuffer data, int start, int stride) {
        var rgb = (ExtQuadLightData) light;
        boolean block = rgb.angelica$isRGBValid();
        boolean sky = rgb.angelica$isSkyRGBValid();
        if (!block && !sky) return;
        rgb.angelica$setRGBValid(false);
        rgb.angelica$setSkyRGBValid(false);
        var computer = TintRegistry.getCurrent();
        for (int i = 0; i < 4; i++) {
            computer.computeTint(
                block ? rgb.angelica$getR()[i] : 0,
                block ? rgb.angelica$getG()[i] : 0,
                block ? rgb.angelica$getB()[i] : 0,
                sky ? Math.max(0, rgb.angelica$getSkyR()[i] - skylightSubtracted) : 0,
                sky ? Math.max(0, rgb.angelica$getSkyG()[i] - skylightSubtracted) : 0,
                sky ? Math.max(0, rgb.angelica$getSkyB()[i] - skylightSubtracted) : 0,
                tint);
            if (tint[0] >= 1 && tint[1] >= 1 && tint[2] >= 1) continue;
            int offset = start + i * stride + 12;
            int base = data.getInt(offset);
            data.putInt(
                offset,
                ColorABGR.pack(
                    Math.min(255, (int) (ColorABGR.unpackRed(base) * tint[0])),
                    Math.min(255, (int) (ColorABGR.unpackGreen(base) * tint[1])),
                    Math.min(255, (int) (ColorABGR.unpackBlue(base) * tint[2])),
                    ColorABGR.unpackAlpha(base)));
        }
    }

    private static class Capture extends DirectTessellator {

        private static final Capture SHARED = new Capture();
        private byte[] states = new byte[128];
        private int origin, size, state;

        private Capture() {
            super(AccessorPortalTessellator.ipclassic$sharedBuffer());
        }

        private Capture(int capacity) {
            super(capacity);
        }

        private void begin(int first) {
            origin = first;
            size = state = 0;
        }

        /*
         * Angelica adds these setters to Tessellator at runtime. Direct writes bypass its rawBuffer hooks.
         */
        public void angelica$setAppliedAo(boolean enabled) {
            flag(StateAwareTessellator.RENDERED_WITH_VANILLA_AO, enabled);
        }

        public void angelica$setNoDirectionalShading(boolean enabled) {
            flag(StateAwareTessellator.NO_DIRECTIONAL_SHADING, enabled);
        }

        private void flag(int bit, boolean enabled) {
            int next = enabled ? state | bit : state & ~bit;
            if (next == state) return;
            flush(getVertexCount());
            state = next;
        }

        private void flush(int end) {
            int count = end - origin;
            if (count <= size) return;
            if (count > states.length) states = Arrays.copyOf(states, Math.max(count, states.length * 2));
            Arrays.fill(states, size, count, (byte) state);
            size = count;
        }

        private int quadState(int vertex) {
            int i = vertex - origin;
            if (i + 4 > size) return 0;
            return states[i] & states[i + 1] & states[i + 2] & states[i + 3];
        }
    }

    private static class Renderer extends RenderBlocks implements PortalCutFaces.Lighting {

        private final DirectTessellator tess;
        private final Capture capture;
        private final World world;
        private final int originX, originY, originZ;
        private final boolean separate, diffuse, replaceAo, shaders;
        private final List<IDynamicLightSource> lights;
        private PortalBlockLighting lighting;
        private int depth;

        private Renderer(IBlockAccess blocks, DirectTessellator tess, int x, int y, int z) {
            super(blocks);
            this.tess = tess;
            world = blocks instanceof World source ? source : null;
            capture = tess instanceof Capture current ? current : null;
            originX = x;
            originY = y;
            originZ = z;
            separate = PortalCompatibility.separateAo();
            diffuse = PortalCompatibility.directionalShading();
            shaders = PortalShaders.materialGeneration() >= 0;
            replaceAo = separate
                || Minecraft.isAmbientOcclusionEnabled() && ClientProxy.options().quality.useCeleritasSmoothLighting;
            if (!DynamicLights.isEnabled()) lights = null;
            else if (blocks instanceof RemoteBlocks remote) lights = SceneLights.sources(remote, x, y, z);
            else lights = blocks == Minecraft.getMinecraft().theWorld ? DynamicLights.get()
                .getSourcesForChunk(x, y, z) : null;
        }

        private PortalBlockLighting lighting() {
            if (lighting != null) return lighting;
            var cached = IDLE.get();
            IDLE.remove();
            if (cached == null || cached.diffuse != diffuse
                || cached.color != (separate ? ChunkColorWriter.SEPARATE_AO : ChunkColorWriter.EMBEDDIUM))
                cached = new PortalBlockLighting(new LightDataCache(), separate, diffuse);
            cached.skylightSubtracted = world == null ? 0 : world.skylightSubtracted;
            cached.worldCache.setWorld(cached.tint != null && world != null ? world : blockAccess);
            cached.worldCache.reset(originX, originY, originZ);
            cached.smooth.reset();
            cached.flat.reset();
            return lighting = cached;
        }

        /*
         * Vanilla and modded renderers ask the same Angelica hook before emitting unshaded tints.
         */
        public boolean angelica$shouldApplyCeleritasAO() {
            return depth != 0 && capture != null && replaceAo && TessellatorManager.get() == capture;
        }

        @Override
        public boolean renderBlockByRenderType(Block block, int x, int y, int z) {
            if (depth != 0) return super.renderBlockByRenderType(block, x, y, z);
            int first = tess.getVertexCount();
            if (capture != null) capture.begin(first);
            depth++;
            try {
                boolean rendered = super.renderBlockByRenderType(block, x, y, z);
                int end = tess.getVertexCount();
                if (end > first) {
                    if (capture != null && capture.state != 0) capture.flush(end);
                    custom(block, x, y, z, first, end);
                    if (lights != null && !lights.isEmpty()) dynamic(first, end);
                }
                return rendered;
            } finally {
                depth--;
            }
        }

        @Override
        public void lightCut(Block block, int x, int y, int z, int first) {
            int end = tess.getVertexCount();
            lighting().apply(
                tess.getWriteBuffer(),
                first,
                end,
                tess.getVertexFormat()
                    .getVertexSize(),
                x,
                y,
                z,
                Minecraft.isAmbientOcclusionEnabled() && block.getLightValue() == 0);
            if (lights != null && !lights.isEmpty()) dynamic(first, end);
        }

        private void custom(Block block, int x, int y, int z, int first, int end) {
            boolean fluid = shaders && (block.getMaterial() == Material.water || block.getMaterial() == Material.lava);
            if (diffuse && !fluid && (capture == null || capture.size == 0)) return;
            lighting().apply(
                tess.getWriteBuffer(),
                first,
                end,
                tess.getVertexFormat()
                    .getVertexSize(),
                x,
                y,
                z,
                Minecraft.isAmbientOcclusionEnabled() && block.getLightValue() == 0,
                false,
                fluid,
                capture);
        }

        private void dynamic(int first, int end) {
            var data = tess.getWriteBuffer();
            int stride = tess.getVertexFormat()
                .getVertexSize();
            var dynamic = DynamicLights.get();
            for (int pos = first * stride; pos < end * stride; pos += stride) {
                double level = dynamic.getDynamicLightLevelFromSources(
                    originX + data.getFloat(pos),
                    originY + data.getFloat(pos + 4),
                    originZ + data.getFloat(pos + 8),
                    lights);
                if (level > 0) data.putInt(pos + 24, dynamic.getLightmapWithDynamicLight(level, data.getInt(pos + 24)));
            }
        }
    }
}
