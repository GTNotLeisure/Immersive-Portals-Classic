package dev.immersiveportals.classic.travel;

import java.util.Random;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.init.Blocks;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import dev.immersiveportals.classic.server.PortalStreaming;
import dev.immersiveportals.classic.travel.NetherFrame.Cell;

public class PortalLight extends Block {

    public static final int NETHER = 0;
    public static final int END = 1;

    public PortalLight() {
        super(Material.portal);
        setBlockName("ipclassic.portal_light");
        setBlockTextureName("portal");
        setLightLevel(1);
        setLightOpacity(0);
        disableStats();
    }

    @Override
    public boolean isAir(IBlockAccess world, int x, int y, int z) {
        return true;
    }

    @Override
    public boolean isReplaceable(IBlockAccess world, int x, int y, int z) {
        return true;
    }

    @Override
    public boolean renderAsNormalBlock() {
        return false;
    }

    @Override
    public int getRenderType() {
        return -1;
    }

    @Override
    public boolean isOpaqueCube() {
        return false;
    }

    @Override
    public boolean isCollidable() {
        return false;
    }

    @Override
    public AxisAlignedBB getCollisionBoundingBoxFromPool(World world, int x, int y, int z) {
        return null;
    }

    @Override
    public int getMobilityFlag() {
        return 1;
    }

    @Override
    public int quantityDropped(Random random) {
        return 0;
    }

    @Override
    public void onBlockAdded(World world, int x, int y, int z) {
        if (!world.isRemote) world.scheduleBlockUpdate(x, y, z, this, 100 + world.rand.nextInt(100));
    }

    @Override
    public void onNeighborBlockChange(World world, int x, int y, int z, Block neighbor) {
        if (!world.isRemote) {
            NetherPortals.markDirty(world, x, y, z);
        }
    }

    @Override
    public void updateTick(World world, int x, int y, int z, Random random) {
        if (!(world instanceof WorldServer server) || !PortalStreaming.tickets()
            .isLive(server)) return;
        var cell = new Cell(x, y, z);
        if (!cell.loaded(server) || cell.block(server) != this) return;
        int metadata = server.getBlockMetadata(x, y, z);
        if (metadata != NETHER && metadata != END) return;
        if (FrameChanges.writable(server) && !NetherPortals.ownsLight(server, cell, metadata)
            && FrameChanges.matches(server, cell, this, metadata)
            && cell.set(server, Blocks.air)) return;
        server.scheduleBlockUpdate(x, y, z, this, 200 + random.nextInt(200));
    }
}
