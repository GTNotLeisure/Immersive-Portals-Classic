package dev.immersiveportals.classic.compat;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Locale;

import net.minecraft.block.Block;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.item.ItemStack;
import net.minecraft.stats.StatList;
import net.minecraft.util.MathHelper;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.IShearable;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.api.PortalHarvest;
import dev.immersiveportals.classic.api.PortalHarvest.Action;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.mixins.late.MixinPortalTinkersArea;
import dev.immersiveportals.classic.mixins.late.MixinPortalTinkersScythe;
import tconstruct.items.tools.LumberAxe;
import tconstruct.library.TConstructRegistry;
import tconstruct.library.tools.AOEHarvestTool;
import tconstruct.library.tools.ToolCore;
import tconstruct.library.util.AoEExclusionList;
import tconstruct.util.config.PHConstruct;

public class TinkersHarvest {

    private TinkersHarvest() {}

    @Optional.Method(modid = Mods.Id.TINKERS_CONSTRUCT)
    public static boolean begin(ItemStack stack, Action action) {
        if (!stack.hasTagCompound() || !(stack.getItem() instanceof ToolCore tool)) return false;
        if (!action.additional() && usable(stack)) {
            if (tool instanceof MixinPortalTinkersScythe) {
                return new Area(action.target(), 1, 1, 1, null).onPortalStartBreak(stack, action);
            }
            if (tool instanceof AOEHarvestTool area && !action.player()
                .isSneaking()) {
                var cell = action.target();
                var world = cell.world();
                var block = world.getBlock(cell.x(), cell.y(), cell.z());
                int meta = world.getBlockMetadata(cell.x(), cell.y(), cell.z());
                if (area.isEffective(block, meta)) {
                    if (area instanceof LumberAxe && block.isWood(world, cell.x(), cell.y(), cell.z()))
                        return new Tree(cell).onPortalStartBreak(stack, action);
                    return area(area, stack, action).onPortalStartBreak(stack, action);
                }
            }
        }
        return modifiers(stack, action);
    }

    private static boolean usable(ItemStack stack) {
        return stack.hasTagCompound() && !stack.getTagCompound()
            .getCompoundTag("InfiTool")
            .getBoolean("Broken");
    }

    @Optional.Method(modid = Mods.Id.TINKERS_CONSTRUCT)
    private static Area area(AOEHarvestTool tool, ItemStack stack, Action action) {
        var tags = stack.getTagCompound()
            .getCompoundTag("InfiTool");
        int width = tool.breakRadius + (tags.getBoolean("Width++") ? 1 : 0);
        int height = tool.breakRadius + (tags.getBoolean("Height++") ? 1 : 0);
        int depth = tool.breakDepth;
        String name = "tool." + ((MixinPortalTinkersArea) tool).ipclassic$areaName()
            .toLowerCase(Locale.ROOT);
        var center = action.target();
        return switch (action.side()) {
            case 0, 1 -> (MathHelper.floor_double(action.yaw() / 90F + 0.5D) & 1) == 0
                ? new Area(center, width, depth, height, name)
                : new Area(center, height, depth, width, name);
            case 4, 5 -> new Area(center, depth, height, width, name);
            default -> new Area(center, width, height, depth, name);
        };
    }

    @Optional.Method(modid = Mods.Id.TINKERS_CONSTRUCT)
    private static boolean modifiers(ItemStack stack, Action action) {
        var tool = (ToolCore) stack.getItem();
        var cell = action.target();
        boolean consumed = false;
        for (var modifier : TConstructRegistry.activeModifiers) {
            if (!action.current()) return true;
            consumed |= modifier.beforeBlockBreak(tool, stack, cell.x(), cell.y(), cell.z(), action.player());
        }
        if (consumed || !action.current()) return true;
        return tool instanceof MixinPortalTinkersScythe scythe && usable(stack)
            && !action.player().capabilities.isCreativeMode
            && shear(scythe, stack, action);
    }

    private static boolean matches(MixinPortalTinkersScythe tool, Block block) {
        for (var material : tool.ipclassic$scytheMaterials()) if (block.getMaterial() == material) return true;
        return false;
    }

    private static boolean shear(MixinPortalTinkersScythe tool, ItemStack stack, Action action) {
        if (EnchantmentHelper.getEnchantmentLevel(Enchantment.silkTouch.effectId, stack) <= 0) return false;
        var cell = action.target();
        var world = cell.world();
        int x = cell.x(), y = cell.y(), z = cell.z();
        var block = world.getBlock(x, y, z);
        if (!(block instanceof IShearable target) || !matches(tool, block)
            || !target.isShearable(stack, world, x, y, z)) return false;
        if (!action.current()) return true;
        var drops = target.onSheared(
            stack,
            world,
            x,
            y,
            z,
            EnchantmentHelper.getEnchantmentLevel(Enchantment.fortune.effectId, stack));
        if (!action.current()) return true;
        float hardness = block.getBlockHardness(world, x, y, z);
        if (!world.setBlockToAir(x, y, z)) return true;
        for (var drop : drops) {
            var item = new EntityItem(
                world,
                x + .15 + world.rand.nextDouble() * .7,
                y + .15 + world.rand.nextDouble() * .7,
                z + .15 + world.rand.nextDouble() * .7,
                drop);
            item.delayBeforeCanPickup = 10;
            world.spawnEntityInWorld(item);
        }
        var player = action.player();
        if (hardness > 0) stack.func_150999_a(world, block, x, y, z, player);
        player.addStat(StatList.mineBlockStatArray[Block.getIdFromBlock(block)], 1);
        return true;
    }

    private static class Area extends HarvestArea {

        private final String name;

        private Area(Cell c, int x, int y, int z, String name) {
            super(c.x() - x, c.y() - y, c.z() - z, c.x() + x + 1, c.y() + y + 1, c.z() + z + 1);
            this.name = name;
        }

        @Override
        protected boolean valid(ItemStack stack, Action action) {
            return usable(stack) && (name == null || !action.player()
                .isSneaking());
        }

        @Override
        @Optional.Method(modid = Mods.Id.TINKERS_CONSTRUCT)
        protected boolean eligible(Cell cell, ItemStack stack, Action action) {
            var world = cell.world();
            int x = cell.x(), y = cell.y(), z = cell.z();
            var block = world.getBlock(x, y, z);
            if (block.getBlockHardness(world, x, y, z) < 0) return false;
            if (name == null)
                return stack.getItem() instanceof MixinPortalTinkersScythe scythe && matches(scythe, block);
            int meta = world.getBlockMetadata(x, y, z);
            if (AoEExclusionList.isBlockExcluded(name, block, meta) || !(stack.getItem() instanceof AOEHarvestTool tool)
                || !tool.isEffective(block, meta)) return false;
            var center = action.target();
            var reference = world.getBlock(center.x(), center.y(), center.z());
            var player = action.player();
            float base = ForgeHooks.blockStrength(reference, player, world, center.x(), center.y(), center.z());
            float strength = ForgeHooks.blockStrength(block, player, world, x, y, z);
            return strength > 0 && (strength >= .5F || base <= strength * PHConstruct.HarvestToolAOERelativeStrength)
                && ForgeHooks.canHarvestBlock(block, player, meta);
        }

        @Override
        protected boolean finish(ItemStack stack, Action action) {
            return modifiers(stack, action);
        }
    }

    private static class Tree implements PortalHarvest {

        private static final int MAX_NODES = 16384;
        private final HashSet<Cell> visited = new HashSet<>();
        private final ArrayDeque<Cell> pending = new ArrayDeque<>();
        private final ArrayDeque<Cell> logs = new ArrayDeque<>();
        private Cell highest;
        private boolean detected;

        private Tree(Cell start) {
            highest = start;
            pending.add(start);
            visited.add(start);
        }

        @Override
        @Optional.Method(modid = Mods.Id.TINKERS_CONSTRUCT)
        public boolean onPortalStartBreak(ItemStack stack, Action action) {
            if (!usable(stack) || action.player()
                .isSneaking() || !action.current() || !(stack.getItem() instanceof LumberAxe axe)) return true;
            int work = 0;
            while (!pending.isEmpty() && work++ < 512) {
                var cell = pending.removeFirst();
                if (!wood(cell, axe)) continue;
                if (!cell.equals(action.target())) logs.addLast(cell);
                if (cell.y() > highest.y()) highest = cell;
                if (visited.size() >= MAX_NODES) return modifiers(stack, action);
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) for (int dy = 0; dy <= 1; dy++) {
                    var next = new Cell(cell.world(), cell.x() + dx, cell.y() + dy, cell.z() + dz);
                    if (visited.add(next)) pending.addLast(next);
                }
            }
            if (!pending.isEmpty()) return action.defer(this);
            if (!detected) {
                if (!leaves()) return area(axe, stack, action).onPortalStartBreak(stack, action);
                detected = true;
                visited.clear();
            }
            long started = System.nanoTime();
            work = 0;
            while (!logs.isEmpty() && usable(stack) && work++ < 128) {
                var log = logs.removeFirst();
                action.harvest(
                    log.x(),
                    log.y(),
                    log.z(),
                    cell -> wood(cell, axe) && ForgeHooks.canHarvestBlock(
                        cell.world()
                            .getBlock(cell.x(), cell.y(), cell.z()),
                        action.player(),
                        cell.world()
                            .getBlockMetadata(cell.x(), cell.y(), cell.z())));
                if ((work & 15) == 0 && System.nanoTime() - started > 2_500_000L) break;
            }
            if (!usable(stack) || !action.current()) return true;
            return logs.isEmpty() ? modifiers(stack, action) : action.defer(this);
        }

        @Optional.Method(modid = Mods.Id.TINKERS_CONSTRUCT)
        private static boolean wood(Cell cell, LumberAxe axe) {
            if (!cell.loaded()) return false;
            var world = cell.world();
            int x = cell.x(), y = cell.y(), z = cell.z();
            var block = world.getBlock(x, y, z);
            return block.isWood(world, x, y, z) && block.getBlockHardness(world, x, y, z) >= 0
                && axe.isEffective(block, world.getBlockMetadata(x, y, z));
        }

        private boolean leaves() {
            var world = highest.world();
            int leaves = 0;
            for (int x = highest.x() - 1; x <= highest.x() + 1; x++)
                for (int y = highest.y() - 1; y <= highest.y() + 1; y++)
                    for (int z = highest.z() - 1; z <= highest.z() + 1; z++) {
                        if (new Cell(world, x, y, z).loaded() && world.getBlock(x, y, z)
                            .isLeaves(world, x, y, z) && ++leaves >= 5) return true;
                    }
            return false;
        }
    }
}
