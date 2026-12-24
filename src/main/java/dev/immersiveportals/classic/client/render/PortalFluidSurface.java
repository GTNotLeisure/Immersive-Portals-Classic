package dev.immersiveportals.classic.client.render;

import net.minecraft.block.Block;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fluids.IFluidBlock;
import net.minecraftforge.fluids.RenderBlockFluid;

import dev.immersiveportals.classic.core.geom.FaceClip;
import dev.immersiveportals.classic.core.geom.FaceClip.Face;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Plane3D;
import dev.immersiveportals.classic.core.math.Vec3D;

public class PortalFluidSurface {

    private static final double INSET = .001F;
    private final float[] samples = new float[9];
    private final float[] corner = new float[4];
    private Plane3D diagonal;
    private Plane3D west;
    private Plane3D east;
    private Box3D volume;

    public int sample(IBlockAccess blocks, RenderBlocks renderer, Block block, int x, int y, int z) {
        double nw, sw, se, ne;
        boolean rising = false;
        if (block instanceof BlockFluidBase fluid) {
            rising = BlockFluidBase.getDensity(blocks, x, y, z) <= 0;
            var nativeRenderer = RenderBlockFluid.instance;
            float center = nativeRenderer.getFluidHeightForRender(blocks, x, y, z, fluid);
            if (center == 1) nw = sw = se = ne = 1;
            else {
                samples[4] = center;
                for (int i = 0; i < samples.length; i++) {
                    if (i != 4) samples[i] = nativeRenderer
                        .getFluidHeightForRender(blocks, x + i / 3 - 1, y, z + i % 3 - 1, fluid);
                }
                nw = average(nativeRenderer, 0, 1, 3);
                sw = average(nativeRenderer, 1, 2, 5);
                se = average(nativeRenderer, 5, 7, 8);
                ne = average(nativeRenderer, 3, 6, 7);
            }
        } else if (block instanceof IFluidBlock fluid && blocks instanceof World world) {
            double fill = fluid.getFilledPercentage(world, x, y, z);
            rising = fill < 0;
            nw = sw = se = ne = Math.abs(fill);
        } else {
            var material = block.getMaterial();
            nw = renderer.getLiquidHeight(x, y, z, material);
            sw = renderer.getLiquidHeight(x, y, z + 1, material);
            se = renderer.getLiquidHeight(x + 1, y, z + 1, material);
            ne = renderer.getLiquidHeight(x + 1, y, z, material);
        }
        if (!Double.isFinite(nw + sw + se + ne)) return 0;
        double inset = block.shouldSideBeRendered(blocks, x, y + (rising ? -1 : 1), z, rising ? 0 : 1) ? INSET : 0;
        nw = height(nw, inset);
        sw = height(sw, inset);
        se = height(se, inset);
        ne = height(ne, inset);
        double h = Math.max(Math.max(nw, ne), Math.max(sw, se));
        if (h <= 0) return 0;
        volume = new Box3D(x, rising ? y + 1 - h : y, z, x + 1, rising ? y + 1 : y + h, z + 1);
        if (nw == sw && nw == se && nw == ne) {
            diagonal = null;
            return 1;
        }
        var origin = new Vec3D(x, rising ? y + 1 - nw : y + nw, z);
        double sign = rising ? 1 : -1;
        diagonal = new Plane3D(origin, new Vec3D(-1, 0, 1).normalized());
        west = new Plane3D(origin, new Vec3D(se - sw, sign, sw - nw).normalized());
        east = new Plane3D(origin, new Vec3D(ne - nw, sign, se - ne).normalized());
        return 2;
    }

    private static double height(double value, double inset) {
        return Math.max(0, Math.min(1, value) - inset);
    }

    private float average(RenderBlockFluid renderer, int a, int b, int c) {
        corner[0] = samples[a];
        corner[1] = samples[b];
        corner[2] = samples[c];
        corner[3] = samples[4];
        return renderer.getFluidHeightAverage(corner);
    }

    public Box3D volume() {
        return volume;
    }

    public int clip(FaceClip clip, Face face, int half) {
        if (diagonal == null) return clip.clip(face, volume);
        return half == 0 ? clip.clip(face, volume, diagonal, west, true)
            : clip.clip(face, volume, diagonal.flipped(), east, false);
    }
}
