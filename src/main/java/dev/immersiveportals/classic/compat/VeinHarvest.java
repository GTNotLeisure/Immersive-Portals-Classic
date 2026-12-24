package dev.immersiveportals.classic.compat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.world.BlockEvent;

import com.reavaritia.common.items.MatterCluster;
import com.science.gtnl.common.item.items.VeinMiningPickaxe;
import com.science.gtnl.config.ItemConfig;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.api.PortalHarvest;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.mixins.late.AccessorPortalVein;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import it.unimi.dsi.fastutil.ints.Int2BooleanOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;

public class VeinHarvest implements PortalHarvest {

    private static final int MAX_VISITED = 262144;
    private static final ThreadLocal<VeinHarvest> ACTIVE = new ThreadLocal<>();
    private final Long2IntOpenHashMap visited = new Long2IntOpenHashMap();
    private final LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
    private final IntArrayFIFOQueue gaps = new IntArrayFIFOQueue();
    private final Reference2ReferenceOpenHashMap<Block, Int2BooleanOpenHashMap> cache = new Reference2ReferenceOpenHashMap<>();
    private final List<ItemStack> drops = new ArrayList<>();
    private final Block original;
    private final int variant;
    private final Set<String> names;
    private final boolean precise;
    private final int range;
    private final int amount;
    private int broken;
    private Cell capturing;
    private EntityPlayerMP miner;
    private ItemStack equipped;

    private VeinHarvest(Cell origin, boolean precise, int range, int amount) {
        this.precise = precise;
        this.range = range;
        this.amount = amount;
        var world = origin.world();
        original = world.getBlock(origin.x(), origin.y(), origin.z());
        int meta = world.getBlockMetadata(origin.x(), origin.y(), origin.z());
        variant = variant(origin, meta);
        names = AccessorPortalVein.ipclassic$oreNames(original, meta);
        visited.defaultReturnValue(Integer.MAX_VALUE);
        visited.put(pack(origin.x(), origin.y(), origin.z()), -1);
        expand(origin, 0);
    }

    @Optional.Method(modid = Mods.Id.GTNL)
    public static boolean begin(ItemStack stack, Action action) {
        if (ACTIVE.get() != null || !action.player()
            .isSneaking()
            || !VeinMiningPickaxe.isChainEnabled(stack)
            || action.player()
                .getHeldItem() != stack)
            return false;
        int range = Math.min(VeinMiningPickaxe.getRange(stack), ItemConfig.vein_miner_pickaxe.maxRange);
        int amount = Math.min(VeinMiningPickaxe.getAmount(stack), ItemConfig.vein_miner_pickaxe.maxAmount);
        if (range < 0 || amount <= 0 || hungry(action.player())) return false;
        return new VeinHarvest(action.target(), VeinMiningPickaxe.isPreciseMode(stack), range, amount)
            .onPortalStartBreak(stack, action);
    }

    private static boolean hungry(EntityPlayerMP player) {
        var food = player.getFoodStats();
        return !player.capabilities.isCreativeMode && food.getFoodLevel() <= 0 && food.getSaturationLevel() <= 0;
    }

    private static long pack(int x, int y, int z) {
        return ((long) x & 0x3FFFFFF) << 34 | ((long) z & 0x3FFFFFF) << 8 | y;
    }

    private void expand(Cell cell, int gap) {
        if (visited.size() >= MAX_VISITED) return;
        for (var side : ForgeDirection.VALID_DIRECTIONS) {
            var next = cell.step(side, 1);
            if (next.y() < 0 || next.y() > 255) continue;
            long key = pack(next.x(), next.y(), next.z());
            if (gap >= visited.get(key)) continue;
            visited.put(key, gap);
            queue.enqueue(key);
            gaps.enqueue(gap);
        }
    }

    @Optional.Method(modid = Mods.Id.GREG_TECH)
    private static int variant(Cell cell, int meta) {
        return cell.tile() instanceof IGregTechTileEntity machine ? machine.getMetaTileID() : meta;
    }

    private boolean matches(Cell cell) {
        var world = cell.world();
        int x = cell.x(), y = cell.y(), z = cell.z();
        var block = world.getBlock(x, y, z);
        if (block == Blocks.air || block.getBlockHardness(world, x, y, z) < 0) return false;
        int meta = variant(cell, world.getBlockMetadata(x, y, z));
        return block == original && (!precise || variant == meta)
            || AccessorPortalVein.ipclassic$matchesOre(block, meta, names, precise, cache);
    }

    @Override
    @Optional.Method(modid = Mods.Id.GTNL)
    public boolean onPortalStartBreak(ItemStack stack, Action action) {
        var player = action.player();
        if (ACTIVE.get() != null || !action.current()
            || !player.isSneaking()
            || hungry(player)
            || !VeinMiningPickaxe.isChainEnabled(stack)
            || VeinMiningPickaxe.isPreciseMode(stack) != precise
            || Math.min(VeinMiningPickaxe.getRange(stack), ItemConfig.vein_miner_pickaxe.maxRange) != range
            || Math.min(VeinMiningPickaxe.getAmount(stack), ItemConfig.vein_miner_pickaxe.maxAmount) != amount)
            return true;
        miner = player;
        equipped = stack;
        ACTIVE.set(this);
        try {
            advance(stack, action);
        } finally {
            ACTIVE.remove();
            miner = null;
            equipped = null;
            capturing = null;
            flush(action.target());
        }
        return true;
    }

    private void advance(ItemStack stack, Action action) {
        var origin = action.target();
        long started = System.nanoTime();
        int work = 0;
        while (!queue.isEmpty() && broken < amount - 1 && work++ < 1024) {
            if ((work & 15) == 0 && System.nanoTime() - started >= 2_500_000L) break;
            long key = queue.dequeueLong();
            int gap = gaps.dequeueInt();
            if (visited.get(key) != gap) continue;
            visited.put(key, -1);
            var cell = new Cell(origin.world(), (int) (key << 4 >> 38), (int) (key & 255), (int) (key << 30 >> 38));
            if (!cell.loaded() || !Protection.allowEdit(miner, cell.world(), cell.x(), cell.y(), cell.z())) continue;
            if (matches(cell)) {
                capturing = cell;
                boolean changed = action.harvest(cell.x(), cell.y(), cell.z(), this::matches);
                capturing = null;
                if (!changed) {
                    if (!action.current()) return;
                    continue;
                }
                account(stack, cell);
                if (!action.current()) return;
                gap = 0;
            } else if (gap < range) gap++;
            else continue;
            expand(cell, gap);
        }
        if (!queue.isEmpty() && broken < amount - 1) {
            action.defer(this);
            return;
        }
        capturing = origin;
        if (action.harvestTarget()) account(stack, origin);
    }

    private void account(ItemStack stack, Cell cell) {
        if (broken++ % 50 == 0) miner.getFoodStats()
            .addExhaustion(1F);
        if (miner.capabilities.isCreativeMode || miner.getHeldItem() != stack
            || stack.stackSize <= 0
            || cell.world().rand.nextFloat() >= .5F
            || stack.getMaxDamage() <= 0) return;
        if (stack.getItemDamage() + 1 < stack.getMaxDamage()) stack.setItemDamage(stack.getItemDamage() + 1);
        else {
            miner.worldObj.playSoundAtEntity(miner, "random.break", 1, 1);
            stack.stackSize--;
            if (stack.stackSize <= 0) miner.destroyCurrentEquippedItem();
        }
    }

    public static void collect(BlockEvent.HarvestDropsEvent event) {
        var vein = ACTIVE.get();
        if (vein == null || vein.capturing == null
            || event.harvester != vein.miner
            || vein.miner.getHeldItem() != vein.equipped
            || vein.equipped.stackSize <= 0) return;
        var cell = vein.capturing;
        if (cell.world() != event.world || cell.x() != event.x || cell.y() != event.y || cell.z() != event.z) return;
        vein.capturing = null;
        for (var stack : event.drops) if (stack != null && stack.stackSize > 0) vein.drops.add(stack.copy());
        event.drops.clear();
    }

    @Optional.Method(modid = Mods.Id.REAVARITIA)
    private void flush(Cell origin) {
        if (drops.isEmpty()) return;
        InfinityHarvest.dropClusters(origin, drops, MatterCluster::makeReAvaritiaClusters);
        drops.clear();
    }
}
