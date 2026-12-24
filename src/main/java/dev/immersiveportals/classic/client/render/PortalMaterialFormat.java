package dev.immersiveportals.classic.client.render;

import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import net.coderbot.iris.block_rendering.BlockMaterialMapping;
import net.coderbot.iris.block_rendering.BlockRenderingSettings;
import net.coderbot.iris.gl.shader.ProgramCreator;
import net.coderbot.iris.vertices.ExtendedDataHelper;
import net.coderbot.iris.vertices.IrisQuadView;
import net.coderbot.iris.vertices.NormalHelper;
import net.minecraft.block.Block;
import net.minecraft.block.BlockDoublePlant;
import net.minecraft.block.material.Material;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.IBlockAccess;

import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

import com.gtnewhorizon.gtnhlib.bytebuf.MemoryUtilities;
import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizon.gtnhlib.client.renderer.vao.IVertexArrayObject;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormatElement;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.writers.IVertexAttributeWriter;
import com.gtnewhorizons.angelica.glsm.GLSMVertexInput;
import com.gtnewhorizons.angelica.glsm.ffp.FfpExtendedAttribs;
import com.gtnewhorizons.angelica.rendering.BlockMaterialAttribute;
import com.gtnewhorizons.angelica.rendering.StateAwareTessellator;
import com.gtnewhorizons.angelica.rendering.celeritas.BlockRenderLayer;
import com.prupe.mcpatcher.mal.block.RenderBlocksUtils;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.compat.Mods;

public class PortalMaterialFormat implements PortalCompatibility.Materials {

    private static final boolean MOD_IDS = Mods.angelicaRenderer();
    public static final VertexFormat FORMAT = new VertexFormat(
        DefaultVertexFormat.POSITION_ELEMENT,
        DefaultVertexFormat.COLOR_ELEMENT,
        DefaultVertexFormat.TEXTURE_ELEMENT,
        DefaultVertexFormat.LIGHT_ELEMENT,
        DefaultVertexFormat.NORMAL_ELEMENT,
        new Attributes());

    private static final int STRIDE = FORMAT.getVertexSize();
    private static final Set<Class<?>> WARNED = new HashSet<>();
    private final Quad quad = new Quad();
    private final Map<Block, BlockRenderLayer> layers = MOD_IDS ? blockLayers() : null;

    @Optional.Method(modid = Mods.Id.ANGELICA)
    private static Map<Block, BlockRenderLayer> blockLayers() {
        var overrides = BlockRenderingSettings.INSTANCE.getBlockTypeIds();
        return overrides == null || overrides.isEmpty() ? null : overrides;
    }

    @Override
    @Optional.Method(modid = Mods.Id.ANGELICA)
    public int overridePass(Block block) {
        var layer = layers == null ? null : layers.get(block);
        return layer == null ? -1 : layer.toVanillaPass();
    }

    @Override
    public VertexFormat format() {
        return FORMAT;
    }

    public static void draw(IVertexArrayObject geometry) {
        draw(geometry, -1);
    }

    protected static void draw(IVertexArrayObject geometry, int count) {
        // The FFP fallback would read indices back and derive a second set of tangents and UVs.
        FfpExtendedAttribs.beginInternalDraw();
        try {
            if (count < 0) geometry.draw();
            else geometry.draw(0, count);
        } finally {
            FfpExtendedAttribs.endInternalDraw();
        }
    }

    /**
     * Fill only the vertices just emitted by this block, after any direct buffer resize.
     */
    @Override
    public void write(DirectTessellator tess, int first, Block block, IBlockAccess blocks, int x, int y, int z) {
        boolean liquid = block.getMaterial() == Material.water || block.getMaterial() == Material.lava;
        int meta = blocks.getBlockMetadata(x, y, z);
        int tileId = -1;
        if (!liquid) {
            var settings = BlockRenderingSettings.INSTANCE;
            if (MOD_IDS) tileId = tileMaterial(settings, blocks, block, meta, x, y, z);
            if (settings.hasSnowyEntries() && settings.getSnowyBlocks()
                .contains(block) && RenderBlocksUtils.isSnowCovered(blocks, x, y, z)) {
                meta |= BlockMaterialMapping.SNOWY_META_BIT;
            } else if (block instanceof BlockDoublePlant plant && BlockDoublePlant.func_149887_c(meta)) {
                meta = BlockMaterialMapping.DOUBLE_PLANT_TOP_BIT | (plant.func_149885_e(blocks, x, y, z) & 7);
            }
        }
        write(tess, first, block, meta, liquid, x & 15, y & 15, z & 15, tileId);
    }

    private static int tileMaterial(BlockRenderingSettings settings, IBlockAccess blocks, Block block, int metadata,
        int x, int y, int z) {
        // The host's cache key is just the position. Two simultaneous portal worlds can have different machines there.
        try {
            var rules = settings.getBlockNbtMap();
            if (rules == null || !rules.hasConditions(block)) return -1;
            var tile = blocks.getTileEntity(x, y, z);
            if (tile == null || tile.isInvalid()) return -1;
            var tag = new NBTTagCompound();
            tile.writeToNBT(tag);
            return rules.resolve(block, tag, metadata);
        } catch (RuntimeException | LinkageError failure) {
            if (WARNED.add(block.getClass()))
                ImmersivePortals.LOG.warn("Using the base portal material for {}", block, failure);
            return -1;
        }
    }

    @Override
    public void writePart(DirectTessellator tess, int first, Block block, int metadata, int x, int y, int z) {
        boolean liquid = block.getMaterial() == Material.water || block.getMaterial() == Material.lava;
        write(tess, first, block, metadata, liquid, x & 15, y & 15, z & 15, -1);
    }

    @Override
    public void writeDistant(DirectTessellator tess, int first, Block block, int meta) {
        boolean liquid = block.getMaterial() == Material.water || block.getMaterial() == Material.lava;
        // A merged LOD face has no single block center for the pack's per-block animation.
        write(tess, first, block, meta, liquid, -1, 0, 0, -1);
    }

    private void write(DirectTessellator tess, int first, Block block, int meta, boolean liquid, int x, int y, int z,
        int tileId) {
        int id = tileId == -1 ? BlockMaterialAttribute.blockMaterialId(block, meta) : tileId;
        if (id == -1 && liquid) {
            Block other = counterpart(block);
            if (other != null) id = BlockMaterialAttribute.blockMaterialId(other, meta);
        }
        short type = liquid ? ExtendedDataHelper.FLUID_RENDER_TYPE : ExtendedDataHelper.BLOCK_RENDER_TYPE;
        int light = block.getLightValue() << 24;
        quad.vertices = tess.getWriteBuffer();
        int limit = tess.getVertexCount() * STRIDE;
        for (int base = first * STRIDE; base < limit; base += 4 * STRIDE) {
            short override = quad.vertices.getShort(base + 32);
            short material = override == StateAwareTessellator.UNMAPPED_SHADER_BLOCK_ID ? -1
                : override == -1 ? (short) id : override;
            quad.write(base, material, type, light, x, y, z);
        }
    }

    private static Block counterpart(Block block) {
        if (block == Blocks.water) return Blocks.flowing_water;
        if (block == Blocks.flowing_water) return Blocks.water;
        if (block == Blocks.lava) return Blocks.flowing_lava;
        if (block == Blocks.flowing_lava) return Blocks.lava;
        return null;
    }

    private static class Quad implements IrisQuadView {

        private final Vector3f normal = new Vector3f();
        private ByteBuffer vertices;
        private int base;

        private void write(int offset, short id, short type, int light, int x, int y, int z) {
            base = offset;
            NormalHelper.computeFaceNormal(normal, this);
            if (!(normal.lengthSquared() > 0)) normal.set(0, 1, 0);
            int packed = NormalHelper.packNormal(normal.x, normal.y, normal.z, 0);
            int tangent = NormalHelper.computeTangent(normal.x, normal.y, normal.z, this);
            if ((tangent & 0xFFFFFF) == 0) tangent = fallbackTangent();
            short midU = midpoint(u(0), u(1), u(2), u(3));
            short midV = midpoint(v(0), v(1), v(2), v(3));
            for (int corner = 0; corner < 4; corner++) {
                int vertex = base + corner * STRIDE;
                int mid = x < 0 ? 0 : ExtendedDataHelper.computeMidBlock(x(corner), y(corner), z(corner), x, y, z);
                vertices.putInt(vertex + 28, packed);
                vertices.putShort(vertex + 32, id);
                vertices.putShort(vertex + 34, type);
                vertices.putShort(vertex + 36, midU);
                vertices.putShort(vertex + 38, midV);
                vertices.putInt(vertex + 40, tangent);
                vertices.putInt(vertex + 44, mid | light);
            }
        }

        private int fallbackTangent() {
            float xy = normal.x * normal.x + normal.y * normal.y;
            if (xy == 0) return NormalHelper.packNormal(1, 0, 0, 1);
            float scale = (float) (1 / Math.sqrt(xy));
            return NormalHelper.packNormal(normal.y * scale, -normal.x * scale, 0, 1);
        }

        private static short midpoint(float a, float b, float c, float d) {
            float value = (a + b + c + d) * 0.25f;
            return (short) Math.round(Math.max(0, Math.min(1, value)) * 65535);
        }

        @Override
        public float x(int i) {
            return vertices.getFloat(base + i * STRIDE);
        }

        @Override
        public float y(int i) {
            return vertices.getFloat(base + i * STRIDE + 4);
        }

        @Override
        public float z(int i) {
            return vertices.getFloat(base + i * STRIDE + 8);
        }

        @Override
        public float u(int i) {
            return vertices.getFloat(base + i * STRIDE + 16);
        }

        @Override
        public float v(int i) {
            return vertices.getFloat(base + i * STRIDE + 20);
        }
    }

    private static class Attributes extends VertexFormatElement {

        private Attributes() {
            super(0, Type.BYTE, Usage.PADDING, 16, 0, new Reservation());
        }

        @Override
        public void setupBufferState(long offset, int stride) {
            bind(ProgramCreator.MC_ENTITY, 2, GL11.GL_SHORT, false, stride, offset);
            bind(ProgramCreator.MC_MID_TEX_COORD, 2, GL11.GL_UNSIGNED_SHORT, true, stride, offset + 4);
            bind(ProgramCreator.AT_TANGENT, 4, GL11.GL_BYTE, true, stride, offset + 8);
            bind(ProgramCreator.AT_MIDBLOCK, 4, GL11.GL_BYTE, false, stride, offset + 12);
        }

        private static void bind(int index, int size, int type, boolean normalized, int stride, long offset) {
            GLSMVertexInput.glEnableVertexAttribArray(index);
            GLSMVertexInput.glVertexAttribPointer(index, size, type, normalized, stride, offset);
        }

        @Override
        public void clearBufferState() {
            GLSMVertexInput.glDisableVertexAttribArray(ProgramCreator.MC_ENTITY);
            GLSMVertexInput.glDisableVertexAttribArray(ProgramCreator.MC_MID_TEX_COORD);
            GLSMVertexInput.glDisableVertexAttribArray(ProgramCreator.AT_TANGENT);
            GLSMVertexInput.glDisableVertexAttribArray(ProgramCreator.AT_MIDBLOCK);
        }
    }

    private static class Reservation implements IVertexAttributeWriter {

        private boolean overrides = MOD_IDS;

        @Override
        public int writeAttribute(long pointer, int[] data, int index) {
            MemoryUtilities.memPutShort(pointer, (short) -1);
            return 16;
        }

        @Override
        public int writeAttribute(long pointer, Tessellator tessellator) {
            short id = -1;
            if (overrides && tessellator instanceof StateAwareTessellator state) {
                try {
                    id = state.angelica$getShaderOverrideBlockId();
                } catch (LinkageError failure) {
                    overrides = false;
                    ImmersivePortals.LOG.warn("Using block materials without per-vertex shader overrides", failure);
                }
            }
            MemoryUtilities.memPutShort(pointer, id);
            return 16;
        }

        @Override
        public int readAttribute(long pointer, Tessellator tessellator) {
            return 16;
        }
    }
}
