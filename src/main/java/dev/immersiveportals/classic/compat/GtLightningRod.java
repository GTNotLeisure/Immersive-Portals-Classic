package dev.immersiveportals.classic.compat;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayerFactory;

import com.mojang.authlib.GameProfile;

import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.portal.PortalWeatherPath;

public class GtLightningRod {

    private final Cell base;
    private final PortalWeatherPath path;
    private Block fence;
    private int top;
    private int height;
    private boolean struck;

    private GtLightningRod(Cell base, PortalWeatherPath path) {
        this.base = base;
        this.path = path;
    }

    public static GtLightningRod trace(World world, int x, int y, int z) {
        if (!(world instanceof WorldServer server)) return null;
        var path = PortalWeatherPath.trace(world, x, y + 1, z);
        return path == null ? null : new GtLightningRod(new Cell(server, x, y, z), path);
    }

    public PortalWeatherPath path() {
        return path;
    }

    public int height() {
        if (height == 0) height = path.aligned() ? path.height() : path.airAboveOpening() ? path.ceiling() + 1 : -1;
        return height;
    }

    /*
     * GT decides which fence types form a continuous rod. Only an accepted scan reaches the strike.
     */
    public Block read(int y) {
        var cell = path.aligned() ? path.cell(y) : new Cell(base.world(), base.x(), y, base.z());
        if (cell == null) return Blocks.bedrock;
        var block = cell.world()
            .getBlock(cell.x(), cell.y(), cell.z());
        if (block == Blocks.air) return block;
        if (!path.aligned() && y + 1 > path.openingY() + 1e-6) return Blocks.bedrock;
        fence = block;
        top = y;
        return block;
    }

    public boolean ready() {
        return strike(top) != null;
    }

    public Cell strike(int y) {
        return y == top ? segment(y, 1) : null;
    }

    public void markStruck() {
        struck = true;
    }

    public Cell removal(int y) {
        return struck ? segment(y, 0) : null;
    }

    /*
     * Constructing a bolt can ignite the eight neighboring columns before addWeatherEffect runs.
     */
    private Cell segment(int y, int radius) {
        if (y <= base.y() || y > top) return null;
        var cell = path.cell(y);
        if (cell == null || !cell.loadedWithNeighbors() || cell.tile() != null) return null;
        var world = cell.world();
        var key = "ipclassic:lightning:" + world.provider.dimensionId;
        var id = UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8));
        var actor = FakePlayerFactory.get(world, new GameProfile(id, "[PortalRod]"));
        if (actor.worldObj != world) return null;
        for (int x = cell.x() - radius; x <= cell.x() + radius; x++) {
            for (int z = cell.z() - radius; z <= cell.z() + radius; z++) {
                if (!Protection.allowLink(base.world(), base.x(), base.z(), world, x, z) || world.func_73046_m()
                    .isBlockProtected(world, x, cell.y(), z, actor) || !world.canMineBlock(actor, x, cell.y(), z))
                    return null;
            }
        }
        return cell.equals(path.cell(y)) && world.getBlock(cell.x(), cell.y(), cell.z()) == fence ? cell : null;
    }
}
