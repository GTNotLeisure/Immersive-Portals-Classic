package dev.immersiveportals.classic.client.render;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.init.Blocks;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.IIcon;
import net.minecraft.util.MathHelper;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.fluids.IFluidBlock;

import com.gtnewhorizon.gtnhlib.client.renderer.DirectTessellator;
import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;

import codechicken.lib.vec.Cuboid6;
import codechicken.microblock.BlockMicroMaterial;
import codechicken.microblock.Microblock;
import codechicken.microblock.PostMicroblockClient;
import codechicken.microblock.TMicroOcclusionClient;
import codechicken.multipart.BlockMultipart;
import codechicken.multipart.JIconHitEffects;
import codechicken.multipart.TileMultipart;
import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.client.RemoteBlocks;
import dev.immersiveportals.classic.compat.Mods;
import dev.immersiveportals.classic.compat.SGCraftPortals;
import dev.immersiveportals.classic.core.geom.CylinderShape;
import dev.immersiveportals.classic.core.geom.FaceClip;
import dev.immersiveportals.classic.core.geom.FaceClip.Face;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.PortalSnapshot;
import dev.immersiveportals.classic.portal.BlockBounds;
import dev.immersiveportals.classic.portal.PortalRay;
import gregtech.api.enums.Textures.InvisibleIcon;
import gregtech.api.interfaces.IBlockContainer;
import gregtech.api.interfaces.IBlockWithTextures;
import gregtech.api.interfaces.IColorModulationContainer;
import gregtech.api.interfaces.ITexture;
import gregtech.api.interfaces.tileentity.ICasingTextureProvider;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.interfaces.tileentity.ITexturedTileEntity;
import gregtech.common.render.IIconTexture;

public class PortalCutFaces {

    public interface Lighting {

        void lightCut(Block block, int x, int y, int z, int first);
    }

    private static final double EPSILON = 1e-8;
    private static final Set<Class<?>> WARNED = new HashSet<>();
    private static final Set<Class<?>> TEXTURE_WARNINGS = new HashSet<>();
    private final BitSet sealed = new BitSet();
    private boolean opaquePass;
    private boolean gregTech;
    private boolean multipart;
    private int surfaceIndex;
    private Surface surface;
    private final List<Face> faces = new ArrayList<>();
    private final FaceClip clip = new FaceClip();
    private final List<AxisAlignedBB> parts = new ArrayList<>();
    private final List<Box3D> volumes = new ArrayList<>();
    private final PortalFluidSurface liquid = new PortalFluidSurface();
    private final Box3D bounds;

    public PortalCutFaces(PortalSnapshot portal) {
        if (portal.shape() instanceof CylinderShape cylinder) {
            double angle = Math.abs(cylinder.angleRadians());
            // Keep the chord error below the ray clip tolerance in aperture coordinates.
            int segments = Math.max(
                cylinder.segments(),
                Math.min(2048, (int) Math.ceil(angle * Math.sqrt(Math.abs(cylinder.radius()) / .0016))));
            double offset = cylinder.radius() * (1 / Math.cos(angle / (segments * 2)) - 1);
            strips(portal, cylinder, segments, Math.min(0, offset), false);
            if (portal.drawsBothSides()) strips(portal, cylinder, segments, Math.max(0, offset), true);
        } else {
            var r = portal.shape()
                .bounds();
            var normal = PortalCamera.exitNormal(portal);
            double offset = -PortalCamera.wallInset(portal, normal, portal.exitOrigin()) / portal.warp()
                .scale();
            add(
                portal,
                portal.frame()
                    .toWorld(r.minU(), r.minV(), offset),
                portal.frame()
                    .toWorld(r.maxU(), r.minV(), offset),
                portal.frame()
                    .toWorld(r.maxU(), r.maxV(), offset),
                portal.frame()
                    .toWorld(r.minU(), r.maxV(), offset),
                false);
        }
        var box = faces.get(0)
            .bounds();
        for (int i = 1; i < faces.size(); i++) box = box.union(
            faces.get(i)
                .bounds());
        bounds = box.inflate(EPSILON);
    }

    private void strips(PortalSnapshot portal, CylinderShape cylinder, int count, double offset, boolean flip) {
        var frame = portal.frame();
        var r = cylinder.bounds();
        var a = cylinder.point(frame, r.minU(), r.minV(), offset);
        var d = cylinder.point(frame, r.minU(), r.maxV(), offset);
        for (int i = 1; i <= count; i++) {
            double u = i == count ? r.maxU() : r.minU() + r.width() * i / count;
            var b = cylinder.point(frame, u, r.minV(), offset);
            var c = cylinder.point(frame, u, r.maxV(), offset);
            add(portal, a, b, c, d, flip);
            a = b;
            d = c;
        }
    }

    private void add(PortalSnapshot portal, Vec3D a, Vec3D b, Vec3D c, Vec3D d, boolean flip) {
        var warp = portal.warp();
        if (flip == warp.mirrored())
            faces.add(new Face(warp.applyPoint(a), warp.applyPoint(b), warp.applyPoint(c), warp.applyPoint(d)));
        else faces.add(new Face(warp.applyPoint(d), warp.applyPoint(c), warp.applyPoint(b), warp.applyPoint(a)));
    }

    public boolean intersects(int x, int y, int z) {
        if (bounds.maxX() < x || bounds.minX() > x + 16
            || bounds.maxY() < y
            || bounds.minY() > y + 16
            || bounds.maxZ() < z
            || bounds.minZ() > z + 16) return false;
        var section = new Box3D(x, y, z, x + 16, y + 16, z + 16);
        for (var face : faces) if (face.intersects(section)) return true;
        return false;
    }

    public void emit(IBlockAccess blocks, DirectTessellator tess, PortalCompatibility.Materials materials, int x, int y,
        int z, int pass) {
        if (blocks instanceof RemoteBlocks remote) {
            var data = remote.focusSection(x >> 4, y >> 4, z >> 4);
            if (data == null || !data.hasBlocks()) return;
        }
        var section = new Box3D(x, y, z, x + 16, y + 16, z + 16);
        int depth = TessellatorManager.getDirectCaptureDepth();
        var renderer = PortalCompatibility.blockRenderer(blocks, tess, x, y, z);
        boolean stargates = Mods.sgPortals();
        opaquePass = pass == 0;
        gregTech = Mods.GregTech.atLeast("5.09.54.277");
        multipart = Mods.multipart();
        surfaceIndex = -1;
        if (pass == 0) sealed.clear();
        try {
            tess.setTranslation(-x, -y, -z);
            for (var face : faces) {
                if (!face.intersects(section)) continue;
                var box = face.bounds()
                    .inflate(EPSILON);
                var normal = face.normal();
                var side = PortalRay.cutSide(normal);
                var origin = face.a();
                double extent = (Math.abs(normal.x()) + Math.abs(normal.y()) + Math.abs(normal.z())) * .5;
                int x0 = Math.max(x, MathHelper.floor_double(box.minX()));
                int y0 = Math.max(y, MathHelper.floor_double(box.minY()));
                int z0 = Math.max(z, MathHelper.floor_double(box.minZ()));
                int x1 = Math.min(x + 15, MathHelper.floor_double(box.maxX()));
                int y1 = Math.min(y + 15, MathHelper.floor_double(box.maxY()));
                int z1 = Math.min(z + 15, MathHelper.floor_double(box.maxZ()));
                for (int by = y0; by <= y1; by++) {
                    double dy = (by + .5 - origin.y()) * normal.y();
                    for (int bz = z0; bz <= z1; bz++) {
                        double dz = (bz + .5 - origin.z()) * normal.z();
                        for (int bx = x0; bx <= x1; bx++) {
                            // Same half-open slab as Face.intersects, before any block, collision or fluid lookup.
                            double distance = (bx + .5 - origin.x()) * normal.x() + dy + dz;
                            if (distance >= extent - EPSILON || distance < -extent - EPSILON) continue;
                            var block = blocks.getBlock(bx, by, bz);
                            if (block == Blocks.air || block == Blocks.portal) continue;
                            if (stargates && SGCraftPortals.isStargateBlock(block)) continue;
                            /*
                             * GT may accept both passes for a single base and multiple overlays.
                             */
                            if (pass == 1 && !sealed.isEmpty() && sealed.get(index(bx, by, bz, side))) continue;
                            try {
                                int type = block.getRenderType();
                                if (type < 0 && casing(blocks, block, bx, by, bz, side) == null) continue;
                                if (!PortalCompatibility.canRenderInPass(block, pass, materials)) continue;
                                if (block instanceof IFluidBlock || block.getMaterial()
                                    .isLiquid()) {
                                    liquidCell(blocks, renderer, tess, materials, face, side, block, bx, by, bz);
                                } else {
                                    cell(blocks, renderer, tess, materials, face, side, block, type, bx, by, bz);
                                }
                                if (TessellatorManager.getMainThreadTessellator() != tess)
                                    throw new IllegalStateException("Portal cut renderer left an unbalanced capture");
                            } catch (RuntimeException | LinkageError failure) {
                                PortalTessellatorState.unwind(depth);
                                if (TessellatorManager.getMainThreadTessellator() != tess) throw failure;
                                tess.setTranslation(-x, -y, -z);
                                while ((tess.getVertexCount() & 3) != 0) tess.addVertex(bx, by, bz);
                                if (WARNED.add(block.getClass())) ImmersivePortals.LOG
                                    .warn("Unable to close a portal cross-section of {}", block, failure);
                                PortalCompatibility.releaseRenderer(renderer);
                                renderer = PortalCompatibility.blockRenderer(blocks, tess, x, y, z);
                            }
                        }
                    }
                }
            }
        } finally {
            surface = null;
            if (pass == 1) sealed.clear();
            parts.clear();
            volumes.clear();
            PortalCompatibility.releaseRenderer(renderer);
        }
    }

    private void cell(IBlockAccess blocks, RenderBlocks renderer, DirectTessellator tess,
        PortalCompatibility.Materials materials, Face face, ForgeDirection side, Block block, int type, int x, int y,
        int z) {
        var cell = new Box3D(x, y, z, x + 1, y + 1, z + 1);
        if (multipart && multipartCell(blocks, renderer, tess, materials, face, side, block, x, y, z, cell)) return;
        int first = tess.getVertexCount();
        if (block.isOpaqueCube() && block.renderAsNormalBlock()) {
            section(blocks, renderer, tess, face, side, block, x, y, z, cell);
        } else if (type == 0 || blocks instanceof World) {
            try (var previous = new BlockBounds(block)) {
                block.setBlockBoundsBasedOnState(blocks, x, y, z);
                if (type == 0) {
                    var volume = visualBounds(block, x, y, z).intersection(cell);
                    if (volume != null) section(blocks, renderer, tess, face, side, block, x, y, z, volume);
                } else if (blocks instanceof World world) {
                    collectVolumes(world, face, block, x, y, z, cell);
                    for (var volume : volumes) section(blocks, renderer, tess, face, side, block, x, y, z, volume);
                }
            }
        }
        if (tess.getVertexCount() == first) return;
        if (renderer instanceof Lighting lighting) lighting.lightCut(block, x, y, z, first);
        if (materials != null) materials.write(tess, first, block, blocks, x, y, z);
    }

    @Optional.Method(modid = Mods.Id.FORGE_MULTIPART)
    private boolean multipartCell(IBlockAccess blocks, RenderBlocks renderer, DirectTessellator tess,
        PortalCompatibility.Materials materials, Face face, ForgeDirection side, Block host, int x, int y, int z,
        Box3D cell) {
        if (!(host instanceof BlockMultipart)) return false;
        if (!(blocks.getTileEntity(x, y, z) instanceof TileMultipart tile)) return true;
        volumes.clear();
        for (var part : tile.jPartList()) {
            Block block = null;
            int meta = 0;
            IIcon icon;
            if (part instanceof Microblock micro) {
                var material = micro.getIMaterial();
                if (material == null || !material.canRenderInPass(opaquePass ? 0 : 1)) continue;
                icon = material.getBreakingIcon(side.ordinal());
                if (material instanceof BlockMicroMaterial copied) {
                    block = copied.block();
                    meta = copied.meta();
                }
            } else if (opaquePass && part instanceof JIconHitEffects textured) {
                icon = textured.getBrokenIcon(side.ordinal());
            } else continue;
            if (icon == null) continue;
            int start = volumes.size();
            if (part instanceof PostMicroblockClient post && post.renderBounds1() != null) {
                addPartVolume(face, cell, post.renderBounds1());
                if (post.renderBounds2() != null) addPartVolume(face, cell, post.renderBounds2());
            } else {
                /*
                 * The collision boxes preserve hollow centres. The render bounds trim intersecting covers.
                 */
                var limit = part instanceof TMicroOcclusionClient shrink && shrink.renderBounds() != null
                    ? partBounds(cell, shrink.renderBounds()).intersection(cell)
                    : cell;
                if (limit == null) continue;
                for (var box : part.getCollisionBoxes()) {
                    var volume = partBounds(cell, box).intersection(limit);
                    if (volume != null && face.intersects(volume)) addVolume(volume, volumes.size());
                }
            }
            if (start == volumes.size()) continue;
            int tint = block == null || block == Blocks.grass && side != ForgeDirection.UP ? 0xffffff
                : block.colorMultiplier(blocks, x, y, z);
            var texture = new Surface(icon, tint);
            int first = tess.getVertexCount();
            for (int i = start; i < volumes.size(); i++) {
                var volume = volumes.get(i);
                emitPolygon(
                    blocks,
                    renderer,
                    tess,
                    face,
                    side,
                    host,
                    x,
                    y,
                    z,
                    volume,
                    clip.clip(face, volume),
                    texture);
            }
            if (first == tess.getVertexCount()) continue;
            if (renderer instanceof Lighting lighting) lighting.lightCut(block == null ? host : block, x, y, z, first);
            if (materials != null) {
                if (block == null) materials.write(tess, first, host, blocks, x, y, z);
                else materials.writePart(tess, first, block, meta, x, y, z);
            }
        }
        return true;
    }

    @Optional.Method(modid = Mods.Id.FORGE_MULTIPART)
    private void addPartVolume(Face face, Box3D cell, Cuboid6 box) {
        var volume = partBounds(cell, box).intersection(cell);
        if (volume != null && face.intersects(volume)) addVolume(volume, volumes.size());
    }

    @Optional.Method(modid = Mods.Id.FORGE_MULTIPART)
    private static Box3D partBounds(Box3D cell, Cuboid6 box) {
        return new Box3D(
            cell.minX() + box.min.x,
            cell.minY() + box.min.y,
            cell.minZ() + box.min.z,
            cell.minX() + box.max.x,
            cell.minY() + box.max.y,
            cell.minZ() + box.max.z);
    }

    private static Box3D visualBounds(Block block, int x, int y, int z) {
        return new Box3D(
            x + block.getBlockBoundsMinX(),
            y + block.getBlockBoundsMinY(),
            z + block.getBlockBoundsMinZ(),
            x + block.getBlockBoundsMaxX(),
            y + block.getBlockBoundsMaxY(),
            z + block.getBlockBoundsMaxZ());
    }

    private void collectVolumes(World world, Face face, Block block, int x, int y, int z, Box3D cell) {
        parts.clear();
        try (var visual = new BlockBounds(block)) {
            block.addCollisionBoxesToList(
                world,
                x,
                y,
                z,
                AxisAlignedBB.getBoundingBox(x, y, z, x + 1, y + 1, z + 1),
                parts,
                null);
        }
        volumes.clear();
        for (var part : parts) {
            var volume = new Box3D(part.minX, part.minY, part.minZ, part.maxX, part.maxY, part.maxZ).intersection(cell);
            if (volume != null && face.intersects(volume)) addVolume(volume, volumes.size());
        }
    }

    /**
     * Partition overlapping collision parts so shared glass and multipart surfaces are drawn just once.
     */
    private void addVolume(Box3D box, int before) {
        int start = volumes.size();
        volumes.add(box);
        for (int i = 0; i < before && volumes.size() > start; i++) {
            var occupied = volumes.get(i);
            for (int j = volumes.size() - 1; j >= start; j--) {
                var part = volumes.get(j);
                var overlap = part.intersection(occupied);
                if (overlap == null) continue;
                volumes.remove(j);
                double x0 = part.minX(), x1 = part.maxX(), y0 = part.minY(), y1 = part.maxY();
                double z0 = part.minZ(), z1 = part.maxZ();
                if (x0 < overlap.minX()) volumes.add(new Box3D(x0, y0, z0, overlap.minX(), y1, z1));
                if (x1 > overlap.maxX()) volumes.add(new Box3D(overlap.maxX(), y0, z0, x1, y1, z1));
                x0 = overlap.minX();
                x1 = overlap.maxX();
                if (y0 < overlap.minY()) volumes.add(new Box3D(x0, y0, z0, x1, overlap.minY(), z1));
                if (y1 > overlap.maxY()) volumes.add(new Box3D(x0, overlap.maxY(), z0, x1, y1, z1));
                y0 = overlap.minY();
                y1 = overlap.maxY();
                if (z0 < overlap.minZ()) volumes.add(new Box3D(x0, y0, z0, x1, y1, overlap.minZ()));
                if (z1 > overlap.maxZ()) volumes.add(new Box3D(x0, y0, overlap.maxZ(), x1, y1, z1));
            }
        }
    }

    private void liquidCell(IBlockAccess blocks, RenderBlocks renderer, DirectTessellator tess,
        PortalCompatibility.Materials materials, Face face, ForgeDirection side, Block block, int x, int y, int z) {
        int halves = liquid.sample(blocks, renderer, block, x, y, z);
        if (halves == 0 || !face.intersects(liquid.volume())) return;
        int first = tess.getVertexCount();
        for (int i = 0; i < halves; i++) {
            int count = liquid.clip(clip, face, i);
            emitPolygon(blocks, renderer, tess, face, side, block, x, y, z, liquid.volume(), count, null);
        }
        if (tess.getVertexCount() == first) return;
        if (renderer instanceof Lighting lighting) lighting.lightCut(block, x, y, z, first);
        if (materials != null) materials.write(tess, first, block, blocks, x, y, z);
    }

    private void section(IBlockAccess blocks, RenderBlocks renderer, DirectTessellator tess, Face face,
        ForgeDirection side, Block block, int x, int y, int z, Box3D volume) {
        emitPolygon(blocks, renderer, tess, face, side, block, x, y, z, volume, clip.clip(face, volume), null);
    }

    private void emitPolygon(IBlockAccess blocks, RenderBlocks renderer, DirectTessellator tess, Face face,
        ForgeDirection side, Block block, int x, int y, int z, Box3D volume, int count, Surface part) {
        if (count < 3) return;
        var n = face.normal();
        double edge = n.dot(
            volume.center()
                .sub(face.a()))
            + .5 * (Math.abs(n.x()) * volume.sizeX() + Math.abs(n.y()) * volume.sizeY()
                + Math.abs(n.z()) * volume.sizeZ());
        if (Math.abs(edge) < EPSILON
            && block.shouldSideBeRendered(blocks, x + side.offsetX, y + side.offsetY, z + side.offsetZ, side.ordinal()))
            return;
        var casing = part == null ? casing(blocks, block, x, y, z, side) : part;
        var icon = casing == null ? renderer.getBlockIcon(block, blocks, x, y, z, side.ordinal()) : casing.icon();
        int tint = casing != null ? casing.tint()
            : block == Blocks.grass && side != ForgeDirection.UP ? 0xFFFFFF : block.colorMultiplier(blocks, x, y, z);
        float shade = renderer instanceof Lighting ? 1 : shade(n);
        tess.setColorOpaque_F(
            (tint >> 16 & 255) * shade / 255,
            (tint >> 8 & 255) * shade / 255,
            (tint & 255) * shade / 255);
        int selfLight = block.getMixedBrightnessForBlock(blocks, x, y, z);
        int adjLight = block.getMixedBrightnessForBlock(blocks, x + side.offsetX, y + side.offsetY, z + side.offsetZ);
        int sky = Math.max((selfLight >> 16) & 0xFFFF, (adjLight >> 16) & 0xFFFF);
        int blk = Math.max(selfLight & 0xFFFF, adjLight & 0xFFFF);
        int emission = block.getLightValue(blocks, x, y, z);
        if (emission > 0) blk = Math.max(blk, emission << 4);
        tess.setBrightness((sky << 16) | blk);
        tess.setNormal((float) n.x(), (float) n.y(), (float) n.z());
        for (int i = 1; i + 1 < count; i += 2) {
            vertex(tess, clip.point(0), icon, side, x, y, z);
            vertex(tess, clip.point(i), icon, side, x, y, z);
            vertex(tess, clip.point(i + 1), icon, side, x, y, z);
            vertex(tess, clip.point(Math.min(count - 1, i + 2)), icon, side, x, y, z);
        }
        if (part == null && casing != null && opaquePass) sealed.set(surfaceIndex);
    }

    private Surface casing(IBlockAccess blocks, Block block, int x, int y, int z, ForgeDirection side) {
        if (!gregTech) return null;
        int index = index(x, y, z, side);
        if (index != surfaceIndex) {
            surface = machineSurface(blocks, block, x, y, z, side);
            surfaceIndex = index;
        }
        return surface;
    }

    private static int index(int x, int y, int z, ForgeDirection side) {
        return side.ordinal() << 12 | (y & 15) << 8 | (z & 15) << 4 | x & 15;
    }

    private record Surface(IIcon icon, int tint) {}

    private static Surface machineSurface(IBlockAccess blocks, Block block, int x, int y, int z, ForgeDirection side) {
        try {
            return MachineTextures.base(blocks, block, x, y, z, side);
        } catch (RuntimeException | LinkageError failure) {
            if (TEXTURE_WARNINGS.add(block.getClass()))
                ImmersivePortals.LOG.warn("Using the block icon for portal cuts through {}", block, failure);
            return null;
        }
    }

    private static class MachineTextures {

        @Optional.Method(modid = Mods.Id.GREG_TECH)
        private static Surface base(IBlockAccess blocks, Block block, int x, int y, int z, ForgeDirection side) {
            ITexture[] layers = null;
            if (block instanceof IBlockWithTextures textured) {
                var textures = textured.getTextures(blocks, x, y, z);
                if (textures != null && textures.length > side.ordinal()) layers = textures[side.ordinal()];
            }
            if ((layers == null || layers.length == 0) && block.hasTileEntity(blocks.getBlockMetadata(x, y, z))) {
                var tile = blocks.getTileEntity(x, y, z);
                ICasingTextureProvider provider = null;
                if (tile instanceof ICasingTextureProvider casing) provider = casing;
                else if (tile instanceof IGregTechTileEntity machine && machine.canAccessData()
                    && machine.getMetaTileEntity() instanceof ICasingTextureProvider casing) provider = casing;
                if (provider != null) {
                    var casing = provider.getCasingTexture();
                    if (casing != null && casing.isValidTexture()) {
                        var base = surface(casing, side);
                        if (base != null) return base;
                    }
                }
                if (tile instanceof ITexturedTileEntity textured) layers = textured.getTexture(block, side);
            }
            if (layers == null) return null;
            /*
             * A cut exposes the base material once. A cover or indicator above an unknown base cannot seal it.
             */
            for (var layer : layers) {
                if (layer == null || !layer.isValidTexture()) continue;
                return surface(layer, side);
            }
            return null;
        }

        @Optional.Method(modid = Mods.Id.GREG_TECH)
        private static Surface surface(ITexture layer, ForgeDirection side) {
            IIcon icon;
            int tint = 0xFFFFFF;
            if (layer instanceof IIconTexture texture) icon = texture.getIcon(side.ordinal(), null);
            else if (layer instanceof IBlockContainer copied) {
                var material = copied.getBlock();
                if (material == null || material == Blocks.air) return null;
                icon = material.getIcon(side.ordinal(), copied.getMeta());
                tint = material.getRenderColor(copied.getMeta());
            } else return null;
            if (icon == null || icon == InvisibleIcon.INVISIBLE_ICON) return null;
            if (layer instanceof IColorModulationContainer modulation) {
                var rgb = modulation.getRGBA();
                if (rgb != null && rgb.length >= 3) tint = (rgb[0] & 255) << 16 | (rgb[1] & 255) << 8 | rgb[2] & 255;
            }
            return new Surface(icon, tint);
        }
    }

    private static void vertex(DirectTessellator tess, Vec3D p, IIcon icon, ForgeDirection side, int x, int y, int z) {
        double u = switch (side) {
            case NORTH -> 1 - (p.x() - x);
            case WEST -> p.z() - z;
            case EAST -> 1 - (p.z() - z);
            default -> p.x() - x;
        };
        double v = side.offsetY == 0 ? 1 - (p.y() - y) : p.z() - z;
        tess.addVertexWithUV(
            p.x(),
            p.y(),
            p.z(),
            icon.getInterpolatedU(Math.max(0, Math.min(1, u)) * 16),
            icon.getInterpolatedV(Math.max(0, Math.min(1, v)) * 16));
    }

    private static float shade(Vec3D normal) {
        return (float) (.6 * normal.x() * normal.x() + (normal.y() < 0 ? .5 : 1) * normal.y() * normal.y()
            + .8 * normal.z() * normal.z());
    }
}
