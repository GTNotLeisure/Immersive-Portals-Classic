package dev.immersiveportals.classic.portal;

import net.minecraft.block.Block;
import net.minecraft.world.World;

import dev.immersiveportals.classic.api.PortalStructure.Cell;

public class StructureDamage {

    private record Pending(Block block, Cell local, Cell actual) {}

    private static final ThreadLocal<Pending> PENDING = new ThreadLocal<>();

    public static void clear() {
        PENDING.remove();
    }

    public static void expect(Block block, Cell local, Cell actual) {
        if (actual == null || actual.world() != local.world()) PENDING.set(new Pending(block, local, actual));
    }

    public static Integer consume(Block block, World world, int x, int y, int z) {
        var pending = PENDING.get();
        if (pending == null) return null;
        // Consume once before calling the override again in the resolved world.
        clear();
        var local = pending.local();
        if (pending.block() != block || world != local.world() || x != local.x() || y != local.y() || z != local.z())
            return null;
        var cell = pending.actual();
        if (cell == null || !cell.loaded()
            || cell.world()
                .getBlock(cell.x(), cell.y(), cell.z()) != block)
            return 0;
        return block.getDamageValue(cell.world(), cell.x(), cell.y(), cell.z());
    }
}
