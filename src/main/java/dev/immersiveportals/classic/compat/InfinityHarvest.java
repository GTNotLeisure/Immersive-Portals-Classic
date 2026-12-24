package dev.immersiveportals.classic.compat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalHarvest;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.api.PortalUseEvent;
import fox.spiteful.avaritia.Config;
import fox.spiteful.avaritia.compat.ticon.Tonkers;
import fox.spiteful.avaritia.items.LudicrousItems;
import tconstruct.library.tools.ToolCore;

public class InfinityHarvest extends HarvestArea {

    public record Collector(Set<EntityPlayer> active, Map<EntityPlayer, List<ItemStack>> drops,
        Function<List<ItemStack>, List<ItemStack>> pack) {

        public boolean capture(Action action, BooleanSupplier run) {
            var player = action.player();
            if (drops.get(player) != null || !active.add(player)) return true;
            var batch = new ArrayList<ItemStack>();
            drops.put(player, batch);
            try {
                return run.getAsBoolean();
            } finally {
                active.remove(player);
                drops.remove(player, batch);
                dropClusters(action.target(), batch, pack);
            }
        }
    }

    private final int range;
    private final Predicate<Material> materials;
    private final ToIntFunction<ItemStack> radius;
    private final Collector collector;
    private final boolean pickaxe;

    private InfinityHarvest(Cell center, boolean side, int range, Predicate<Material> materials,
        ToIntFunction<ItemStack> radius, Collector collector, boolean pickaxe) {
        super(
            center.x() - range,
            center.y() - (side ? 1 : range),
            center.z() - range,
            center.x() + range,
            center.y() + (side ? range * 2 - 2 : range),
            center.z() + range);
        this.range = range;
        this.materials = materials;
        this.radius = radius;
        this.collector = collector;
        this.pickaxe = pickaxe;
    }

    @Optional.Method(modid = Mods.Id.AVARITIA)
    private static boolean bedrockEnabled() {
        return Config.bedrockBreaker;
    }

    public static boolean canBreakBedrock() {
        return Mods.avaritiaTools() && bedrockEnabled();
    }

    @Optional.Method(modid = Mods.Id.AVARITIA)
    public static void pickaxe(PortalUseEvent event) {
        request(event, stack -> stack.getItem() == LudicrousItems.infinity_pickaxe, "hammer");
    }

    @Optional.Method(modid = Mods.Id.TINKERS_CONSTRUCT)
    public static void infinityHead(PortalUseEvent event) {
        request(event, InfinityHarvest::hasInfinityHead, null);
    }

    @Optional.Method(modid = Mods.Id.TINKERS_CONSTRUCT)
    private static boolean hasInfinityHead(ItemStack stack) {
        return stack.getItem() instanceof ToolCore tool && stack.hasTagCompound()
            && stack.getTagCompound()
                .getCompoundTag("InfiTool")
                .getInteger("Head") == Tonkers.infinityMetalId
            && tool.canHarvestBlock(Blocks.stone, stack);
    }

    public static void request(PortalUseEvent event, Predicate<ItemStack> matches, String mode) {
        if (event.action != PlayerInteractEvent.Action.LEFT_CLICK_BLOCK || event.face < 0
            || event.world.isRemote
            || event.entityPlayer.capabilities.isCreativeMode
            || !canBreakBedrock()) return;
        var held = event.entityPlayer.getHeldItem();
        if (held == null || !matches.test(held) || !special(event.world, event.x, event.y, event.z)) return;
        event.requestInstantHarvest((stack, action) -> {
            if (held != stack || !matches.test(stack) || !canBreakBedrock() || !action.current()) return true;
            if (mode != null && stack.hasTagCompound()
                && stack.getTagCompound()
                    .getBoolean(mode))
                return !(stack.getItem() instanceof PortalHarvest hook) || hook.onPortalStartBreak(stack, action);
            return removeSpecial(action, null);
        });
    }

    private static boolean special(World world, int x, int y, int z) {
        var block = world.getBlock(x, y, z);
        var material = block.getMaterial();
        return (material == Material.rock || material == Material.iron) && block.getBlockHardness(world, x, y, z) <= -1;
    }

    private static boolean removeSpecial(Action action, Collector collector) {
        var cell = action.target();
        var world = cell.world();
        int x = cell.x(), y = cell.y(), z = cell.z();
        if (!canBreakBedrock() || !special(world, x, y, z) || !action.current()) return true;
        var block = world.getBlock(x, y, z);
        int meta = world.getBlockMetadata(x, y, z);
        var player = action.player();
        ItemStack picked = null;
        if (block.quantityDropped(world.rand) == 0) {
            picked = block.getPickBlock(action.hit(), world, x, y, z, player);
            if (picked == null) picked = new ItemStack(block, 1, meta);
            if (picked.getItem() == null) return true;
        }
        if (!action.current()) return true;
        block.onBlockHarvested(world, x, y, z, meta, player);
        if (!action.current() || !block.removedByPlayer(world, player, x, y, z, picked == null)) return true;
        block.onBlockDestroyedByPlayer(world, x, y, z, meta);
        if (picked == null) block.harvestBlock(world, player, x, y, z, meta);
        else if (collector != null && collector.drops()
            .get(player) != null) collector.drops()
                .get(player)
                .add(picked);
        else drop(cell, picked);
        return true;
    }

    protected static void dropClusters(Cell cell, List<ItemStack> drops,
        Function<List<ItemStack>, List<ItemStack>> pack) {
        if (drops.isEmpty()) return;
        List<ItemStack> packed;
        try {
            packed = pack.apply(drops);
            if (packed == null || packed.isEmpty()) throw new IllegalStateException("Missing matter clusters");
            for (var stack : packed) {
                if (stack == null || stack.getItem() == null || stack.stackSize <= 0)
                    throw new IllegalStateException("Empty matter cluster");
            }
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.warn(
                "Could not pack portal harvest drops at {},{},{}. Keeping the original items",
                cell.x(),
                cell.y(),
                cell.z(),
                failure);
            packed = drops;
        }
        for (var item : packed) drop(cell, item);
    }

    private static void drop(Cell cell, ItemStack stack) {
        if (stack == null || stack.getItem() == null || stack.stackSize <= 0) return;
        var item = new EntityItem(cell.world(), cell.x() + .5, cell.y() + .5, cell.z() + .5, stack);
        item.delayBeforeCanPickup = 10;
        cell.world()
            .spawnEntityInWorld(item);
    }

    public static boolean start(ItemStack stack, Action action, boolean pickaxe, Predicate<Material> materials,
        ToIntFunction<ItemStack> radius, Collector collector) {
        if (action.player()
            .getHeldItem() != stack) return false;
        var center = action.target();
        if (!materials.test(
            center.world()
                .getBlock(center.x(), center.y(), center.z())
                .getMaterial()))
            return false;
        if (action.additional()) {
            if (!special(center.world(), center.x(), center.y(), center.z())) return false;
            return !pickaxe || radius.applyAsInt(stack) <= 0 || removeSpecial(action, collector);
        }
        int range = radius.applyAsInt(stack);
        if (range < 1 || range > 16) return false;
        return new InfinityHarvest(center, action.side() >= 2, range, materials, radius, collector, pickaxe)
            .onPortalStartBreak(stack, action);
    }

    @Override
    public boolean onPortalStartBreak(ItemStack stack, Action action) {
        if (radius.applyAsInt(stack) != range) return true;
        return collector.capture(action, () -> super.onPortalStartBreak(stack, action));
    }

    @Override
    protected boolean eligible(Cell cell, ItemStack stack, Action action) {
        var world = cell.world();
        int x = cell.x(), y = cell.y(), z = cell.z();
        Block block = world.getBlock(x, y, z);
        if (!materials.test(block.getMaterial())) return false;
        if (block.getBlockHardness(world, x, y, z) < 0) return pickaxe && canBreakBedrock() && special(world, x, y, z);
        return block.canHarvestBlock(action.player(), world.getBlockMetadata(x, y, z));
    }

    @Override
    protected boolean finish(ItemStack stack, Action action) {
        var c = action.target();
        if (pickaxe && special(c.world(), c.x(), c.y(), c.z())) return removeSpecial(action, collector);
        action.harvestTarget();
        return true;
    }
}
