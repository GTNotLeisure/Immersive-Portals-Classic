package dev.immersiveportals.classic.compat;

import java.util.ArrayDeque;
import java.util.HashSet;

import net.minecraft.block.Block;
import net.minecraft.item.ItemStack;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.api.PortalHarvest;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.InfinityHarvest.Collector;

public class InfinityTimber implements PortalHarvest {

    private record Node(Cell cell, int remaining, boolean leaves) {}

    private static final int MAX_VISITED = 32768;
    private final HashSet<Cell> visited = new HashSet<>();
    private final ArrayDeque<Node> pending = new ArrayDeque<>();
    private final Block log;
    private final Collector collector;

    private InfinityTimber(Block log, Collector collector) {
        this.log = log;
        this.collector = collector;
    }

    public static boolean start(ItemStack stack, Action action, int distance, Block log, Collector collector) {
        var tree = new InfinityTimber(log, collector);
        var root = action.target();
        if (!tree.matches(root)) return false;
        tree.visited.add(root);
        tree.expand(new Node(root, distance, false));
        return tree.onPortalStartBreak(stack, action);
    }

    private boolean matches(Cell cell) {
        if (!cell.loaded()) return false;
        var world = cell.world();
        int x = cell.x(), y = cell.y(), z = cell.z();
        var block = world.getBlock(x, y, z);
        return (log != null ? block == log : block.isWood(world, x, y, z) || block.isLeaves(world, x, y, z))
            && block.getBlockHardness(world, x, y, z) >= 0;
    }

    private void expand(Node node) {
        if (node.remaining() <= 0 || visited.size() >= MAX_VISITED) return;
        var cell = node.cell();
        if (log == null) {
            for (var side : ForgeDirection.VALID_DIRECTIONS) offer(node, cell.step(side, 1));
        } else {
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                offer(node, new Cell(cell.world(), cell.x() + dx, cell.y() + dy, cell.z() + dz));
            }
        }
    }

    private void offer(Node parent, Cell cell) {
        if (!visited.add(cell) || !matches(cell)) return;
        var world = cell.world();
        int x = cell.x(), y = cell.y(), z = cell.z();
        boolean leaves = log == null && world.getBlock(x, y, z)
            .isLeaves(world, x, y, z);
        int distance = leaves && !parent.leaves() ? 3 : parent.remaining() - 1;
        pending.addLast(new Node(cell, distance, leaves));
    }

    @Override
    public boolean onPortalStartBreak(ItemStack stack, Action action) {
        if (!action.current() || action.player()
            .getHeldItem() != stack
            || action.player()
                .isSneaking() != (log != null))
            return true;
        return collector.capture(action, () -> advance(action));
    }

    private boolean advance(Action action) {
        long started = System.nanoTime();
        int count = 0;
        while (!pending.isEmpty() && count++ < 128) {
            var node = pending.removeFirst();
            var cell = node.cell();
            if (action.harvest(cell.x(), cell.y(), cell.z(), this::matches)) expand(node);
            if ((count & 15) == 0 && System.nanoTime() - started >= 2_500_000L) break;
        }
        if (pending.isEmpty()) action.harvestTarget();
        else action.defer(this);
        return true;
    }
}
