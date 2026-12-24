package dev.immersiveportals.classic.client.render;

import java.util.Arrays;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.init.Blocks;
import net.minecraft.util.IIcon;
import net.minecraft.util.IntHashMap;
import net.minecraft.world.biome.BiomeGenBase;

import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;

import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.roxy.RoxyLodFaces;
import dev.immersiveportals.classic.compat.roxy.RoxyLodSource.State;
import dev.immersiveportals.classic.compat.roxy.RoxyLodSource.Tile;

public class PortalLodGeometry {

    private static final float[] SHADE = { 0.5f, 1, 0.8f, 0.8f, 0.6f, 0.6f };
    private static final int MAX_DETAIL_QUADS = 128;
    private final IntHashMap styles = new IntHashMap();
    private final Tile tile;
    private final int scale;
    private final PortalLodPlan.Coverage coverage;
    private final short[] cells;

    private record Style(Block block, int meta, int pass, int emission, int tint, IIcon[] icons) {

        private static Style of(State state, PortalCompatibility.Materials materials) {
            var block = Block.getBlockFromName(state.name());
            if (block == null || block == Blocks.air) block = Blocks.stone;
            try {
                int override = materials == null ? -1 : materials.overridePass(block);
                return new Style(
                    block,
                    state.meta(),
                    override >= 0 ? override : block.getRenderBlockPass() == 1 ? 1 : 0,
                    block.getLightValue(),
                    block.getRenderColor(state.meta()),
                    new IIcon[6]);
            } catch (RuntimeException | LinkageError failure) {
                return new Style(Blocks.stone, 0, 0, 0, 0xFFFFFF, new IIcon[6]);
            }
        }

        private IIcon icon(int side) {
            if (icons[side] == null) {
                try {
                    icons[side] = block.getIcon(side, meta);
                } catch (RuntimeException | LinkageError failure) {
                    // Some modded blocks can only provide their icon with a live world and tile entity.
                }
                if (icons[side] == null) icons[side] = Blocks.stone.getIcon(side, 0);
            }
            return icons[side];
        }

        private int color(int side, int biomeId) {
            var material = block.getMaterial();
            if (block != Blocks.grass && material != Material.leaves && material != Material.water) return tint;
            var biomes = BiomeGenBase.getBiomeGenArray();
            if (biomeId < 0 || biomeId >= biomes.length || biomes[biomeId] == null) return tint;
            var biome = biomes[biomeId];
            if (block == Blocks.grass) return side == 1 ? biome.getBiomeGrassColor(0, 64, 0) : 0xFFFFFF;
            if (block.getMaterial() == Material.leaves) return biome.getBiomeFoliageColor(0, 64, 0);
            if (block.getMaterial() == Material.water) return biome.getWaterColorMultiplier();
            return tint;
        }
    }

    public PortalLodGeometry(Tile tile, int scale, long hidden) {
        this(tile, scale, new PortalLodPlan.Coverage(hidden));
    }

    public PortalLodGeometry(Tile tile, int scale, PortalLodPlan.Coverage coverage) {
        this(tile, scale, coverage, false);
    }

    protected PortalLodGeometry(Tile tile, int scale, PortalLodPlan.Coverage coverage, boolean dynamic) {
        this.tile = tile;
        this.scale = scale;
        this.coverage = coverage;
        cells = dynamic ? new short[tile.faces().length + MAX_DETAIL_QUADS] : null;
    }

    protected static long[] occupancy(Tile tile) {
        var occupied = new long[8];
        var faces = tile.faces();
        var regions = tile.regions();
        for (int i = 0; i < faces.length; i++) {
            long face = faces[i];
            int region = regions == null ? 0 : regions[i];
            int step = regions == null ? 4 : 1 << (region >> 6);
            int x = coordinate(face, region, 0, step);
            int z = coordinate(face, region, 1, step);
            int y = coordinate(face, region, 2, step);
            occupied[y >> 4] |= 1L << ((x >> 4) + (z >> 4) * 8);
        }
        return occupied;
    }

    /*
     * Faces and region origins both pack their axes in X, Z, Y order.
     */
    private static int coordinate(long face, int region, int axis, int step) {
        int origin = (region >> (axis * 2) & 3) << 5;
        return origin + ((int) (face >>> (axis * 5)) & 31) * step;
    }

    public int scale() {
        return scale;
    }

    protected short[] cells(int vertices) {
        return cells == null ? null : Arrays.copyOf(cells, vertices >> 2);
    }

    public void emit(DirectTessellator tess, PortalCompatibility.Materials materials, int pass) {
        tess.setTranslation(0, 0, 0);
        var palette = tile.palette();
        var blocks = palette.blocks();
        var biomes = palette.biomes();
        boolean diffuse = materials == null || !Mods.angelicaRenderer() || PortalCompatibility.directionalShading();
        int detail = scale == 4 && pass == 0 ? MAX_DETAIL_QUADS : 0;
        int coverageShift = Math.max(2, Integer.numberOfTrailingZeros(scale));
        var faces = tile.faces();
        var regions = tile.regions();
        for (int i = 0; i < faces.length; i++) {
            long face = faces[i];
            int region = regions == null ? 0 : regions[i];
            int step = regions == null ? scale : 1 << (region >> 6);
            int x = coordinate(face, region, 0, step);
            int z = coordinate(face, region, 1, step);
            int y = coordinate(face, region, 2, step);
            if (cells == null && coverage.covered(x >> coverageShift, y >> coverageShift, z >> coverageShift)) continue;
            int id = RoxyLodFaces.block(face);
            var style = (Style) styles.lookup(id);
            if (style == null) {
                style = Style.of(blocks[id], materials);
                styles.addKey(id, style);
            }
            if (style.pass() != pass) continue;
            int side = (int) (face >>> 15) & 7;
            int columns = ((int) (face >>> 18) & 31) + 1;
            int rows = ((int) (face >>> 23) & 15) + 1;
            int biome = biomes[(int) (face >>> 47) & 511];
            int rgb = style.color(side, biome);
            float shade = (diffuse ? SHADE[side] : 1) / 255f;
            tess.setColorOpaque_F((rgb >> 16 & 255) * shade, (rgb >> 8 & 255) * shade, (rgb & 255) * shade);
            int sky = (int) (face >>> 56) & 15;
            int light = Math.max(style.emission(), (int) (face >>> 60));
            tess.setBrightness((sky << 20) | (light << 4));
            int first = tess.getVertexCount();
            var icon = style.icon(side);
            int extra = columns * rows - 1;
            if (extra > 0 && extra <= detail && style.emission() > 0) {
                /*
                 * Repeat bright Voxy tiles at voxel density without subdividing a lava sea.
                 */
                detail -= extra;
                for (int v = 0; v < rows; v++) {
                    for (int u = 0; u < columns; u++) {
                        quad(
                            tess,
                            icon,
                            side,
                            x + (side < 4 ? u : 0) * step,
                            y + (side >= 2 ? v : 0) * step,
                            z + (side < 2 ? v : side >= 4 ? u : 0) * step,
                            step,
                            step,
                            step);
                    }
                }
            } else {
                quad(tess, icon, side, x, y, z, columns * step, rows * step, step);
            }
            if (materials != null) materials.writeDistant(tess, first, style.block(), style.meta());
            if (cells != null) {
                short cell = (short) ((y >> 4) << 6 | (z >> 4) << 3 | (x >> 4));
                Arrays.fill(cells, first >> 2, tess.getVertexCount() >> 2, cell);
            }
        }
    }

    private static void quad(DirectTessellator tess, IIcon icon, int side, int x, int y, int z, int width, int height,
        int step) {
        if (side == 1) y += step;
        if (side == 3) z += step;
        if (side == 5) x += step;
        boolean reverse = side == 1 || side == 2 || side == 5;
        boolean flipU = side == 2 || side == 5;
        float u0 = flipU ? icon.getMaxU() : icon.getMinU();
        float u1 = flipU ? icon.getMinU() : icon.getMaxU();
        float v0 = side < 2 ? icon.getMinV() : icon.getMaxV();
        float v1 = side < 2 ? icon.getMaxV() : icon.getMinV();
        for (int i = 0; i < 4; i++) {
            int corner = reverse ? -i & 3 : i;
            boolean right = corner == 1 || corner == 2;
            boolean high = corner >= 2;
            int u = right ? width : 0;
            int v = high ? height : 0;
            tess.addVertexWithUV(
                x + (side < 4 ? u : 0),
                y + (side >= 2 ? v : 0),
                z + (side < 2 ? v : side >= 4 ? u : 0),
                right ? u1 : u0,
                high ? v1 : v0);
        }
    }
}
