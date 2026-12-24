package dev.immersiveportals.classic.compat;

import net.minecraft.item.ItemStack;

import dev.immersiveportals.classic.api.PortalHarvest;
import dev.immersiveportals.classic.api.PortalStructure.Cell;

public abstract class HarvestArea implements PortalHarvest {

    private static final int MAX_VISITS = 1024;
    private static final int MAX_BREAKS = 128;
    private static final long BUDGET_NANOS = 2_500_000;
    private final int minX;
    private final int minY;
    private final int minZ;
    private final int height;
    private final int depth;
    private final int volume;
    private int index;

    protected HarvestArea(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        this.minX = minX;
        this.minY = Math.max(0, minY);
        this.minZ = minZ;
        height = Math.min(256, maxY) - this.minY;
        depth = maxZ - minZ;
        int width = maxX - minX;
        if (height < 0 || depth < 0 || width < 0 || height > 256 || depth > 256 || width > 256)
            throw new IllegalArgumentException("Invalid harvest bounds");
        volume = width * depth * height;
    }

    protected abstract boolean eligible(Cell cell, ItemStack stack, Action action);

    protected boolean valid(ItemStack stack, Action action) {
        return true;
    }

    protected boolean finish(ItemStack stack, Action action) {
        return false;
    }

    @Override
    public boolean onPortalStartBreak(ItemStack stack, Action action) {
        if (action.additional() || !action.current()) return true;
        var center = action.target();
        long started = System.nanoTime();
        int limit = Math.min(volume, index + MAX_VISITS);
        int broken = 0;
        while (index < limit && broken < MAX_BREAKS) {
            if (!valid(stack, action)) return true;
            int column = index / depth;
            int x = minX + column / height;
            int y = minY + column % height;
            int z = minZ + index % depth;
            index++;
            if (x != center.x() || y != center.y() || z != center.z()) {
                if (action.harvest(x, y, z, cell -> eligible(cell, stack, action))) broken++;
            }
            if ((index & 15) == 0 && System.nanoTime() - started >= BUDGET_NANOS) break;
        }
        if (!valid(stack, action) || !action.current()) return true;
        if (index >= volume) return finish(stack, action);
        action.defer(this);
        return true;
    }
}
