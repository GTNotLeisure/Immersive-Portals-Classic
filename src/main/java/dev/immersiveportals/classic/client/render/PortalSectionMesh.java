package dev.immersiveportals.classic.client.render;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.MinecraftForgeClient;

import org.embeddedt.embeddium.impl.render.viewport.frustum.Frustum;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GLContext;

import com.gtnewhorizon.gtnhlib.client.opengl.GLCaps;
import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.gtnewhorizon.gtnhlib.client.renderer.vao.BaseVAO;
import com.gtnewhorizon.gtnhlib.client.renderer.vao.IVertexArrayObject;
import com.gtnewhorizon.gtnhlib.client.renderer.vao.IndexBuffer;
import com.gtnewhorizon.gtnhlib.client.renderer.vao.VAOManager;
import com.gtnewhorizon.gtnhlib.client.renderer.vao.VertexArrayUnsupported;
import com.gtnewhorizon.gtnhlib.client.renderer.vao.VertexBufferStorage;
import com.gtnewhorizon.gtnhlib.client.renderer.vao.VertexBufferType;
import com.gtnewhorizon.gtnhlib.client.renderer.vbo.IVertexBuffer;
import com.gtnewhorizon.gtnhlib.client.renderer.vbo.VertexBuffer;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.DefaultVertexFormat;
import com.gtnewhorizon.gtnhlib.client.renderer.vertex.VertexFormat;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.RemoteBlocks;
import dev.immersiveportals.classic.client.render.PortalLodPlan.Coverage;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.mixins.early.AccessorWorldRenderPass;
import dev.immersiveportals.classic.net.SectionData;

public class PortalSectionMesh implements AutoCloseable {

    private static final boolean TRACE = Boolean.getBoolean("ipclassic.traceSubmissions")
        || Boolean.getBoolean("ipclassic.debugTransfer");
    private static final Set<Block> WARNED = Collections.newSetFromMap(new IdentityHashMap<>());

    private final int x;
    private final int y;
    private final int z;
    private final int halfExtent;
    private final boolean cut;
    private final int materialGeneration = PortalShaders.materialGeneration();
    private final int lighting = PortalCompatibility.bakedLighting();
    private final IVertexArrayObject[] geometry = new IVertexArrayObject[2];
    private final PortalCompatibility.SpriteCapture sprites;
    private final List<TileEntity> tiles = new ArrayList<>();
    private final List<PortalStaticTile> staticTiles = new ArrayList<>();
    private PowerToolOutlines outlines;
    private short[] departureTiles;
    private PortalTranslucency translucency;
    private LodIndices[] lodIndices;
    private Coverage coverage;
    private boolean tileGeometry;
    private boolean tileDependent;
    private int patchedBytes = -1;
    private int bytes;
    private double sortDistance;
    private long submittedAt;

    public PortalSectionMesh(IBlockAccess blocks, int x, int y, int z) {
        this(blocks, null, null, x, y, z, null);
    }

    protected PortalSectionMesh(IBlockAccess blocks, int x, int y, int z, PortalSectionMesh previous) {
        this(blocks, null, null, x, y, z, previous);
    }

    public PortalSectionMesh(PortalLodGeometry lod, int x, int y, int z) {
        this(null, lod, null, x, y, z, null);
    }

    /*
     * A view borrows the tile's buffers. Its mask stays immutable through deferred and sibling draws.
     */
    protected PortalSectionMesh(PortalSectionMesh tile, Coverage mask) {
        x = tile.x;
        y = tile.y;
        z = tile.z;
        halfExtent = tile.halfExtent;
        cut = false;
        sprites = tile.sprites;
        translucency = tile.translucency;
        lodIndices = tile.lodIndices;
        coverage = mask;
        for (int pass = 0; pass < geometry.length; pass++) {
            var indices = lodIndices[pass];
            if (indices != null && mask.exposes(indices.occupied)) geometry[pass] = tile.geometry[pass];
        }
    }

    private static class LodIndices {

        private static final PortalTranslucency.Scratch SCRATCH = new PortalTranslucency.Scratch();
        private final short[] cells;
        private final long[] occupied = new long[8];
        private Coverage applied = new Coverage(0);
        private int count;

        private LodIndices(short[] cells) {
            this.cells = cells;
            count = cells.length * 6;
            for (int cell : cells) occupied[cell >> 6] |= 1L << (cell & 63);
        }

        private int select(Coverage mask, PortalTranslucency sorted, boolean reordered) {
            if (reordered || !applied.equals(mask)) {
                count = PortalTranslucency.upload(SCRATCH, sorted, cells, mask);
                applied = mask;
            }
            return count;
        }
    }

    public PortalSectionMesh(IBlockAccess blocks, PortalCutFaces faces, int x, int y, int z) {
        this(blocks, null, faces, x, y, z, null);
    }

    private PortalSectionMesh(IBlockAccess blocks, PortalLodGeometry lod, PortalCutFaces faces, int x, int y, int z,
        PortalSectionMesh prior) {
        cut = faces != null;
        this.x = x;
        this.y = y;
        this.z = z;
        halfExtent = lod == null ? 8 : 16 * lod.scale();
        int previous = MinecraftForgeClient.getRenderPass();
        int previousWorldPass = ForgeHooksClient.getWorldRenderPass();
        sprites = PortalCompatibility.captureSprites();
        try (sprites; var ignored = PortalRenderAccess.enter(blocks)) {
            var materials = materialGeneration < 0 ? null : PortalCompatibility.materials();
            var local = lod == null && faces == null ? localColumn(blocks) : null;
            var access = renderAccess(blocks, local);
            for (int pass = 0; pass < geometry.length; pass++) {
                ForgeHooksClient.setRenderPass(pass);
                AccessorWorldRenderPass.ipclassic$setWorldRenderPass(pass);
                capture(
                    blocks,
                    access,
                    local,
                    lod,
                    faces,
                    pass,
                    materials,
                    pass == 0 && prior != null
                        && sameMaterials(prior)
                        && prior.geometry[0] instanceof FixedGeometry fixed ? fixed : null);
            }
        } catch (RuntimeException | Error failure) {
            if (prior != null && geometry[0] == prior.geometry[0]) geometry[0] = null;
            try {
                close();
            } catch (RuntimeException | Error cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        } finally {
            AccessorWorldRenderPass.ipclassic$setWorldRenderPass(previousWorldPass);
            ForgeHooksClient.setRenderPass(previous);
        }
        if (prior != null && geometry[0] == prior.geometry[0]) prior.geometry[0] = null;
    }

    public boolean cut() {
        return cut;
    }

    private void capture(IBlockAccess blocks, IBlockAccess access, Chunk local, PortalLodGeometry lod,
        PortalCutFaces faces, int pass, PortalCompatibility.Materials materials, FixedGeometry prior) {
        try (var ignored = new PortalTessellatorState(TessellatorManager.getVanillaTessellator())) {
            var format = materials == null ? DefaultVertexFormat.POSITION_COLOR_TEXTURE_LIGHT_NORMAL
                : materials.format();
            DirectTessellator tess = faces == null && lod == null ? PortalCompatibility.startBlockCapture(format)
                : TessellatorManager.startCapturingDirect(format);
            tess.startDrawingQuads();
            tess.setColorOpaque_F(1, 1, 1);
            if (faces != null) faces.emit(blocks, tess, materials, x, y, z, pass);
            else if (lod == null) captureBlocks(blocks, access, local, pass, tess, materials);
            else lod.emit(tess, materials, pass);
            tess.draw();
            if (tess.isEmpty()) return;
            if (lod != null) {
                var cells = lod.cells(tess.getVertexCount());
                if (cells != null) {
                    if (lodIndices == null) lodIndices = new LodIndices[2];
                    lodIndices[pass] = new LodIndices(cells);
                    bytes += cells.length * Short.BYTES + 8 * Long.BYTES;
                }
            }
            // The main tessellator may have left its shared byte buffer at a nonzero offset.
            tess.getWriteBuffer()
                .position(0);
            if (materials == null) writeNormals(tess);
            upload(tess, pass, prior);
        }
    }

    private void captureBlocks(IBlockAccess blocks, IBlockAccess access, Chunk local, int pass, DirectTessellator tess,
        PortalCompatibility.Materials materials) {
        var remote = blocks instanceof RemoteBlocks snapshot ? snapshot : null;
        boolean direct = remote != null && remote.getClass() == RemoteBlocks.class;
        boolean collectOutlines = pass == 0 && Mods.PowerToolClassic.isModLoaded();
        var section = remote == null ? null : remote.focusSection(x >> 4, y >> 4, z >> 4);
        if (remote != null && (section == null || !section.hasBlocks())) return;
        int depth = TessellatorManager.getDirectCaptureDepth();
        RenderBlocks renderer = PortalCompatibility.blockRenderer(blocks, tess, x, y, z);
        renderer.blockAccess = access;
        Block opaqueTerrain = null;
        try {
            tess.setTranslation(-x, -y, -z);
            for (int by = y; by < y + 16; by++) {
                for (int bz = z; bz < z + 16; bz++) {
                    int row = (by - y) << 4 | bz - z;
                    int occupied = direct ? remote.occupiedRow(section, row) : 0xffff;
                    if (occupied == 0) continue;
                    int candidates = direct && pass == 0 ? enclosureCandidates(remote, section, row, occupied)
                        : occupied;
                    for (; occupied != 0; occupied &= occupied - 1) {
                        int column = Integer.numberOfTrailingZeros(occupied);
                        int bx = x + column;
                        int cell = row << 4 | column;
                        Block block = direct ? remote.focusedBlock(section, cell)
                            : local == null ? blocks.getBlock(bx, by, bz) : local.getBlock(column, by, bz - z);
                        if (block == opaqueTerrain || block.getMaterial() == Material.air) {
                            continue;
                        }
                        int first = tess.getVertexCount();
                        boolean tileBlock = false;
                        try {
                            int type = block.getRenderType();
                            if (pass == 0 && block.hasTileEntity(
                                section != null ? section.metadata(cell)
                                    : local == null ? blocks.getBlockMetadata(bx, by, bz)
                                        : local.getBlockMetadata(column, by, bz - z))) {
                                tileDependent = true;
                                /*
                                 * A World lookup can create an empty machine before its description arrives.
                                 */
                                TileEntity tile = local == null ? blocks.getTileEntity(bx, by, bz)
                                    : local.getTileEntityUnsafe(column, by, bz - z);
                                if (collectOutlines) outlines = PowerToolOutlines
                                    .capture(outlines, block, type, tile, cell, remote != null);
                                if (tile == null && (section != null || local != null)
                                    && PortalStaticTile.supported(block)) {
                                    var model = PortalStaticTile.capture(blocks, block, bx, by, bz);
                                    if (model != null) staticTiles.add(model);
                                    continue;
                                }
                                if (tile != null && TileEntityRendererDispatcher.instance.hasSpecialRenderer(tile)) {
                                    tiles.add(tile);
                                }
                                tileBlock = tile != null;
                            }
                            if (type != -1 && PortalCompatibility.canRenderInPass(block, pass, materials)) {
                                if (type == 0 && (section != null || blocks instanceof WorldClient)
                                    && (candidates & 1 << column) != 0
                                    && hiddenTerrain(renderer, block, bx, by, bz)) continue;
                                renderer.renderBlockByRenderType(block, bx, by, bz);
                                if (TessellatorManager.getMainThreadTessellator() != tess)
                                    throw new IllegalStateException("Block renderer left an unbalanced direct capture");
                            } else if (pass == 1 && type == 0 && solidCube(block)) {
                                /*
                                 * Cache rejection only after checking shader overrides.
                                 */
                                opaqueTerrain = block;
                            }
                        } catch (RuntimeException | LinkageError failure) {
                            PortalTessellatorState.unwind(depth);
                            // A renderer that popped our capture may already have freed its vertex storage.
                            if (TessellatorManager.getMainThreadTessellator() != tess) throw failure;
                            // A custom block renderer can assume a live tile entity on a snapshot.
                            // Isolate the failing block and keep later quads correctly aligned.
                            if (WARNED.add(block)) {
                                ImmersivePortals.LOG
                                    .warn("Skipping an incompatible portal block renderer for {}", block, failure);
                            }
                            PortalCompatibility.releaseRenderer(renderer);
                            renderer = PortalCompatibility.blockRenderer(blocks, tess, x, y, z);
                            renderer.blockAccess = access;
                            tess.setTranslation(-x, -y, -z);
                        }
                        if (tess.getVertexCount() > first) {
                            tileGeometry |= tileBlock;
                            while ((tess.getVertexCount() & 3) != 0) tess.addVertex(bx, by, bz);
                            if (materials != null) materials.write(tess, first, block, blocks, bx, by, bz);
                        }
                    }
                }
            }
        } finally {
            PortalCompatibility.releaseRenderer(renderer);
        }
    }

    /*
     * Use native lighting neighbors and keep tile identity in the live world.
     */
    private IBlockAccess renderAccess(IBlockAccess blocks, Chunk local) {
        if (local == null || y == 240 || x <= -30_000_000 || x >= 29_999_984 || z <= -30_000_000 || z >= 29_999_984)
            return blocks;
        return new ChunkCache(local.worldObj, x - 1, y - 1, z - 1, x + 17, y + 17, z + 17, 1);
    }

    /*
     * Reuse the exact populated column only for a complete live section on the render thread.
     */
    private Chunk localColumn(IBlockAccess blocks) {
        if (!(blocks instanceof WorldClient world) || world.getClass() != WorldClient.class
            || ((x | y | z) & 15) != 0
            || y < 0
            || y >= 256
            || x < -30_000_000
            || x >= 30_000_000
            || z < -30_000_000
            || z >= 30_000_000) return null;
        var client = Minecraft.getMinecraft();
        if (client == null || client.theWorld != world || !client.func_152345_ab()) return null;
        var provider = world.getChunkProvider();
        if (provider == null || provider.getClass() != ChunkProviderClient.class) return null;
        var column = provider.provideChunk(x >> 4, z >> 4);
        return column != null && column.getClass() == Chunk.class
            && column.worldObj == world
            && column.xPosition == x >> 4
            && column.zPosition == z >> 4
            && column.isChunkLoaded
            && column.isTerrainPopulated
            && !column.isEmpty() ? column : null;
    }

    /*
     * Known air rules out enclosure. Occupied neighbors and section edges still require the usual face checks.
     */
    private static int enclosureCandidates(RemoteBlocks remote, SectionData section, int row, int occupied) {
        int candidates = occupied & (occupied << 1 | 1) & (occupied >>> 1 | 0x8000);
        if (candidates == 0) return 0;
        if (row >= 16) candidates &= remote.occupiedRow(section, row - 16);
        if (row < 240) candidates &= remote.occupiedRow(section, row + 16);
        if ((row & 15) != 0) candidates &= remote.occupiedRow(section, row - 1);
        if ((row & 15) != 15) candidates &= remote.occupiedRow(section, row + 1);
        return candidates;
    }

    private static boolean solidCube(Block block) {
        return block.isOpaqueCube() && block.renderAsNormalBlock() && block.getRenderBlockPass() == 0;
    }

    /**
     * Skip enclosed solid full cubes only in the terrain pass. Cut surfaces are drawn separately.
     */
    private static boolean hiddenTerrain(RenderBlocks renderer, Block block, int x, int y, int z) {
        if (renderer.renderAllFaces || !solidCube(block)) return false;
        var blocks = renderer.blockAccess;
        return !block.shouldSideBeRendered(blocks, x, y - 1, z, 0)
            && !block.shouldSideBeRendered(blocks, x, y + 1, z, 1)
            && !block.shouldSideBeRendered(blocks, x, y, z - 1, 2)
            && !block.shouldSideBeRendered(blocks, x, y, z + 1, 3)
            && !block.shouldSideBeRendered(blocks, x - 1, y, z, 4)
            && !block.shouldSideBeRendered(blocks, x + 1, y, z, 5);
    }

    private void upload(DirectTessellator tess, int pass, FixedGeometry prior) {
        int vertices = tess.getVertexCount();
        boolean sortable = pass == 1 && vertices >= 8;
        if (sortable) translucency = new PortalTranslucency(tess);
        int count = vertices / 4 * 6;
        GL11.glPushClientAttrib(GL11.GL_CLIENT_VERTEX_ARRAY_BIT);
        try {
            var format = tess.getVertexFormat();
            var data = tess.getWriteBuffer();
            boolean mutable = sortable || lodIndices != null;
            if (!mutable && vertices <= FixedGeometry.CAPACITY && VAOManager.isVaoEnabled()) {
                boolean incremental = pass == 0 && tileGeometry && (data.remaining() & 7) == 0;
                if (incremental && prior != null) patchedBytes = prior.patch(format, data, count);
                geometry[pass] = incremental && patchedBytes >= 0 ? prior
                    : FixedGeometry.upload(format, data, count, incremental);
                if (incremental) bytes += data.remaining();
                bytes += vertices * format.getVertexSize() + count * Short.BYTES;
                return;
            }
            IndexBuffer indices = mutable ? new IndexBuffer() : IndexBuffer.convertQuadsToTrigs(vertices);
            try {
                if (mutable) indices.upload(vertices);
                bytes += vertices * format.getVertexSize() + count * indices.getDataSize();
                // Take ownership before either the client attribute stack or the tessellator is restored.
                geometry[pass] = VAOManager.isVaoEnabled()
                    ? VertexBufferType.IMMUTABLE.allocate(format, GL11.GL_TRIANGLES, data, count, indices)
                    : new IndexedBuffer(new VertexBuffer(format, GL11.GL_TRIANGLES, data, count), indices);
            } catch (RuntimeException | Error failure) {
                try {
                    indices.delete();
                } catch (RuntimeException | Error cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        } finally {
            GL11.glPopClientAttrib();
        }
    }

    private static class FixedGeometry extends BaseVAO {

        private static final int CAPACITY = 1 << 16;
        private static final Map<ContextCapabilities, Indices> BUFFERS = new IdentityHashMap<>();

        private static class Indices {

            private final IndexBuffer buffer = IndexBuffer.convertQuadsToTrigs(CAPACITY);
            private int users;
        }

        private final ContextCapabilities context;
        private final long[] contents;
        private Indices indices;

        private FixedGeometry(IVertexBuffer vertices, long[] contents) {
            super(vertices);
            this.contents = contents;
            context = GLContext.getCapabilities();
            indices = BUFFERS.computeIfAbsent(context, ignored -> new Indices());
            indices.users++;
        }

        private static FixedGeometry upload(VertexFormat format, ByteBuffer data, int count, boolean incremental) {
            var contents = incremental ? new long[data.remaining() / Long.BYTES] : null;
            if (contents != null) data.asLongBuffer()
                .get(contents);
            IVertexBuffer vertices = GLCaps.bufferStorageSupported()
                ? new VertexBufferStorage(format, GL11.GL_TRIANGLES, incremental ? GL44.GL_DYNAMIC_STORAGE_BIT : 0)
                : new VertexBuffer(format, GL11.GL_TRIANGLES);
            try {
                vertices.allocate(data, count);
                return new FixedGeometry(vertices, contents);
            } catch (RuntimeException | Error failure) {
                try {
                    vertices.delete();
                } catch (RuntimeException | Error cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        }

        /*
         * Keep the existing VAO and indices. Compare the complete baked stream including lighting and shader
         * attributes.
         */
        private int patch(VertexFormat format, ByteBuffer data, int count) {
            if (contents == null || contents.length * Long.BYTES != data.remaining()
                || vbo.getVertexCount() != count
                || vbo.getVertexFormat() != format
                || context != GLContext.getCapabilities()) return -1;
            var values = data.asLongBuffer();
            int first = 0, end = contents.length;
            while (first < end && contents[first] == values.get(first)) first++;
            if (first == end) return 0;
            while (contents[end - 1] == values.get(end - 1)) end--;
            int start = first * Long.BYTES;
            var delta = data.duplicate();
            delta.limit(data.position() + end * Long.BYTES);
            delta.position(data.position() + start);
            vbo.update(delta, start);
            values.position(first);
            values.get(contents, first, end - first);
            return (end - first) * Long.BYTES;
        }

        @Override
        protected void setupVAOStates() {
            super.setupVAOStates();
            indices.buffer.bind();
        }

        @Override
        public void draw() {
            draw(0, vbo.getVertexCount());
        }

        @Override
        public void draw(int first, int count) {
            draw(vbo.getDrawMode(), first, count);
        }

        @Override
        public void draw(int mode, int first, int count) {
            GL11.glDrawElements(mode, count, indices.buffer.getDataType(), (long) first * indices.buffer.getDataSize());
        }

        @Override
        public void delete() {
            var shared = indices;
            if (shared == null) return;
            indices = null;
            try {
                super.delete();
            } finally {
                if (--shared.users == 0) {
                    BUFFERS.remove(context);
                    shared.buffer.delete();
                }
            }
        }
    }

    private static class IndexedBuffer extends VertexArrayUnsupported {

        private final IndexBuffer indices;

        private IndexedBuffer(VertexBuffer vertices, IndexBuffer indices) {
            super(vertices);
            this.indices = indices;
        }

        @Override
        protected void setupVAOStates() {
            super.setupVAOStates();
            indices.bind();
        }

        @Override
        protected void cleanupVAOStates() {
            indices.unbind();
            super.cleanupVAOStates();
        }

        @Override
        public void draw() {
            GL11.glDrawElements(GL11.GL_TRIANGLES, vbo.getVertexCount(), indices.getDataType(), 0L);
        }

        @Override
        public void draw(int first, int count) {
            GL11.glDrawElements(GL11.GL_TRIANGLES, count, indices.getDataType(), (long) first * indices.getDataSize());
        }

        @Override
        public void delete() {
            try {
                indices.delete();
            } finally {
                super.delete();
            }
        }
    }

    public List<TileEntity> tiles() {
        return tiles;
    }

    protected PowerToolOutlines outlines() {
        return outlines;
    }

    public List<PortalStaticTile> staticTiles() {
        return staticTiles;
    }

    /*
     * Keep only local positions and simple models so the departing world can be collected.
     */
    protected void detachTiles(Chunk column) {
        if (outlines != null) outlines.detach();
        int size = tiles.size() + staticTiles.size();
        if (size == 0) return;
        if (!column.isChunkLoaded || !column.isTerrainPopulated
            || column.xPosition != sectionX()
            || column.zPosition != sectionZ()) {
            tiles.clear();
            staticTiles.clear();
            return;
        }
        short[] cells = new short[size];
        int count = 0;
        for (var model : staticTiles) {
            var box = model.bounds();
            cells[count++] = cell((int) box.minX(), (int) box.minY(), (int) box.minZ());
        }
        try {
            for (var tile : tiles) {
                int bx = tile.xCoord, by = tile.yCoord, bz = tile.zCoord;
                if (bx >> 4 != sectionX() || by >> 4 != sectionY() || bz >> 4 != sectionZ()) continue;
                try {
                    if (tile.isInvalid() || tile.getWorldObj() != column.worldObj
                        || column.getTileEntityUnsafe(bx & 15, by, bz & 15) != tile) continue;
                    cells[count++] = cell(bx, by, bz);
                    var block = column.getBlock(bx & 15, by, bz & 15);
                    if (!PortalStaticTile.supported(block)) continue;
                    var model = PortalStaticTile.capture(column.worldObj, block, bx, by, bz, tile);
                    if (model != null) staticTiles.add(model);
                } catch (RuntimeException | LinkageError failure) {
                    if (WARNED.add(tile.blockType)) ImmersivePortals.LOG
                        .warn("Skipping an incompatible departing portal tile for {}", tile.getClass(), failure);
                }
            }
        } finally {
            tiles.clear();
        }
        if (count != 0) departureTiles = count == size ? cells : Arrays.copyOf(cells, count);
    }

    private static short cell(int x, int y, int z) {
        return (short) ((y & 15) << 8 | (z & 15) << 4 | x & 15);
    }

    protected short[] departureTiles() {
        return departureTiles;
    }

    protected boolean tileDependent() {
        return tileDependent;
    }

    protected boolean hasTiles() {
        return departureTiles != null || !tiles.isEmpty() || !staticTiles.isEmpty();
    }

    public boolean hasTranslucent() {
        return geometry[1] != null;
    }

    protected boolean hasOpaque() {
        return geometry[0] != null;
    }

    public boolean hasContents() {
        return coverage != null ? hasOpaque() || hasTranslucent() : bytes > 0 || hasTiles() || outlines != null;
    }

    // RenderBlocks emits brightness and color, but leaves normals unset for most cube faces.
    // Compute a single normal per quad from the two diagonals, including non-axis-aligned models.
    private static void writeNormals(DirectTessellator tess) {
        ByteBuffer data = tess.getWriteBuffer();
        int stride = tess.getVertexFormat()
            .getVertexSize();
        int limit = tess.getVertexCount() * stride;
        for (int i = 0; i + 4 * stride <= limit; i += 4 * stride) {
            int b = i + stride;
            int c = i + 2 * stride;
            int d = i + 3 * stride;
            float ax = data.getFloat(c) - data.getFloat(i);
            float ay = data.getFloat(c + 4) - data.getFloat(i + 4);
            float az = data.getFloat(c + 8) - data.getFloat(i + 8);
            float bx = data.getFloat(d) - data.getFloat(b);
            float by = data.getFloat(d + 4) - data.getFloat(b + 4);
            float bz = data.getFloat(d + 8) - data.getFloat(b + 8);
            float nx = ay * bz - az * by;
            float ny = az * bx - ax * bz;
            float nz = ax * by - ay * bx;
            float length = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
            if (!(length > 0)) continue;
            float scale = 127f / length;
            for (int j = i + stride - 4; j < i + 4 * stride; j += stride) {
                data.put(j, (byte) Math.round(nx * scale));
                data.put(j + 1, (byte) Math.round(ny * scale));
                data.put(j + 2, (byte) Math.round(nz * scale));
            }
        }
    }

    public boolean nativeReady(WorldClient world) {
        return SectionReadiness.ready(world, x >> 4, y >> 4, z >> 4);
    }

    public boolean materialsCurrent() {
        return generationCurrent() && lighting == PortalCompatibility.bakedLighting();
    }

    protected boolean generationCurrent() {
        return materialGeneration == PortalShaders.materialGeneration();
    }

    protected boolean sameMaterials(PortalSectionMesh other) {
        return materialGeneration == other.materialGeneration && lighting == other.lighting;
    }

    protected boolean terrainSection() {
        return halfExtent == 8 && !cut && bytes > 0;
    }

    protected int sectionX() {
        return x >> 4;
    }

    protected int sectionY() {
        return y >> 4;
    }

    protected int sectionZ() {
        return z >> 4;
    }

    public int bytes() {
        return bytes;
    }

    public double distanceSquared(Vec3D point) {
        double dx = x + halfExtent - point.x();
        double dy = y + Math.min(128, halfExtent) - point.y();
        double dz = z + halfExtent - point.z();
        return dx * dx + dy * dy + dz * dz;
    }

    protected static void sortVisible(List<PortalSectionMesh> meshes, Vec3D eye) {
        if (meshes.size() < 2) return;
        /*
         * Only the finished list order is retained by a view. Siblings can reuse each mesh's sort key.
         */
        double previous = 0;
        boolean ordered = true;
        for (var mesh : meshes) {
            double distance = mesh.distanceSquared(eye);
            mesh.sortDistance = distance;
            if (ordered && Double.compare(previous, distance) > 0) ordered = false;
            previous = distance;
        }
        if (!ordered) meshes.sort((left, right) -> Double.compare(left.sortDistance, right.sortDistance));
    }

    @Optional.Method(modid = Mods.Id.ANGELICA)
    public boolean castsShadow(Frustum frustum, Vec3D eye) {
        // Include faces extending across a section boundary. Subtract the eye before converting to floats.
        float left = (float) (x - eye.x() - 1);
        float bottom = (float) (y - eye.y() - 1);
        float front = (float) (z - eye.z() - 1);
        int width = halfExtent * 2 + 2;
        return frustum.testAab(left, bottom, front, left + width, bottom + Math.min(258, width), front + width);
    }

    /**
     * The shadow depth test takes the nearest caster. Sorting by the viewer would rewrite the shared color indices.
     */
    public void drawShadow(Vec3D eye, int pass) {
        draw(eye, pass, null);
    }

    private static class SpriteUsage implements Predicate<Object> {

        private final Object[] recent = new Object[128];

        @Override
        public boolean test(Object sprite) {
            /*
             * Hash collisions may repeat a notification but never suppress a different sprite.
             */
            int slot = System.identityHashCode(sprite) & (recent.length - 1);
            if (recent[slot] == sprite) return false;
            recent[slot] = sprite;
            return true;
        }
    }

    protected static void drawOpaque(List<PortalSectionMesh> meshes, Vec3D eye, Predicate<PortalSectionMesh> visible) {
        drawPass(meshes, eye, 0, visible, null);
    }

    protected static void drawTranslucent(List<PortalSectionMesh> meshes, Vec3D eye,
        PortalTranslucency.Scratch scratch) {
        drawPass(meshes, eye, 1, null, scratch);
    }

    /*
     * A native VAO restores its own vertex and index bindings. Only emulated arrays require per-draw cleanup.
     */
    private static void drawPass(List<PortalSectionMesh> meshes, Vec3D eye, int pass,
        Predicate<PortalSectionMesh> visible, PortalTranslucency.Scratch scratch) {
        int size = meshes.size();
        var usage = pass == 0 && size >= 16 && Mods.angelicaRenderer() ? new SpriteUsage() : null;
        BaseVAO bound = null;
        try {
            for (int i = 0; i < size; i++) {
                var mesh = meshes.get(pass == 0 ? i : size - 1 - i);
                if (visible != null && !visible.test(mesh)) continue;
                if (pass == 0) mesh.sprites.markUsed(usage);
                var vao = mesh.geometry[pass];
                if (vao == null) continue;
                if (vao instanceof BaseVAO next) bound = next;
                else if (bound != null) {
                    bound.unbind();
                    bound = null;
                }
                mesh.drawGeometry(eye, pass, scratch, bound == null);
            }
        } finally {
            if (bound != null) bound.unbind();
        }
    }

    public void draw(Vec3D eye, int pass, PortalTranslucency.Scratch scratch) {
        if (pass == 0) sprites.markUsed();
        drawGeometry(eye, pass, scratch, true);
    }

    private void drawGeometry(Vec3D eye, int pass, PortalTranslucency.Scratch scratch, boolean unbind) {
        IVertexArrayObject vao = geometry[pass];
        if (vao == null) {
            return;
        }
        GL11.glPushMatrix();
        try {
            GL11.glTranslated(x - eye.x(), y - eye.y(), z - eye.z());
            vao.bind();
            try {
                if (coverage != null) {
                    var sorted = pass == 1 ? translucency : null;
                    boolean changed = sorted != null && scratch != null && sorted.sort(scratch, eye, x, y, z);
                    int count = lodIndices[pass].select(coverage, sorted, changed);
                    if (materialGeneration >= 0) PortalCompatibility.drawMaterials(vao, count);
                    else vao.draw(0, count);
                } else {
                    if (pass == 1 && translucency != null && scratch != null) {
                        translucency.update(scratch, eye, x, y, z);
                    }
                    if (materialGeneration >= 0) PortalCompatibility.drawMaterials(vao);
                    else vao.draw();
                }
                if (TRACE && pass == 0) submittedAt = System.nanoTime();
            } finally {
                if (unbind) vao.unbind();
            }
        } finally {
            GL11.glPopMatrix();
        }
    }

    @Override
    public void close() {
        var opaque = geometry[0];
        var transparent = geometry[1];
        geometry[0] = geometry[1] = null;
        translucency = null;
        lodIndices = null;
        if (coverage != null) return;
        tiles.clear();
        staticTiles.clear();
        outlines = null;
        departureTiles = null;
        bytes = 0;
        try {
            if (opaque != null) opaque.delete();
        } finally {
            if (transparent != null) transparent.delete();
        }
    }
}
