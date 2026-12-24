package dev.immersiveportals.classic.compat;

import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.world.World;
import net.minecraftforge.fluids.FluidStack;

import dev.immersiveportals.classic.api.PortalStructure.Cell;

public class GtWater {

    private static final ThreadLocal<GtWater> ACTIVE = new ThreadLocal<>();
    private static final int BUCKET = 1000;

    private final GtWater previous;
    private final Object machine;
    private final GtStructureWork work;
    private FluidStack source;
    private int remaining;
    private Runnable debit;
    private boolean charged;
    private boolean filled;
    private boolean failed;

    private GtWater(GtWater previous, Object machine, GtStructureWork work) {
        this.previous = previous;
        this.machine = machine;
        this.work = work;
    }

    public static boolean check(Object machine, BooleanSupplier nativeCheck) {
        var previous = ACTIVE.get();
        for (var pool = previous; pool != null; pool = pool.previous) {
            if (pool.machine == machine) return false;
        }
        var work = GtStructureWork.begin(machine);
        if (work == null) return nativeCheck.getAsBoolean();
        var pool = new GtWater(previous, machine, work);
        ACTIVE.set(pool);
        boolean result;
        boolean valid;
        try {
            result = work.ready() && nativeCheck.getAsBoolean();
        } finally {
            try {
                pool.refund();
                valid = work.finish();
            } finally {
                if (previous == null) ACTIVE.remove();
                else ACTIVE.set(previous);
            }
        }
        return result && valid && !pool.failed;
    }

    public static GtWater current(Object machine) {
        var pool = ACTIVE.get();
        return pool != null && pool.machine == machine ? pool : null;
    }

    public Block read(Object host, int x, int y, int z) {
        if (source != null) refund();
        if (failed) return Blocks.bedrock;
        filled = false;
        var block = host instanceof World world ? work.read(world, x, y, z) : work.offset(host, x, y, z);
        if (block != null) return block;
        failed = true;
        return Blocks.bedrock;
    }

    public int metadata(Object host, int x, int y, int z) {
        return failed ? 0 : work.metadata(host, x, y, z);
    }

    /*
     * A fishing pond loops over all input stacks for the same empty cell. Charge at most one bucket.
     */
    public void reserve(FluidStack stack, int amount, Runnable deduction) {
        if (filled || failed) return;
        if (source != null || !work.ready() || stack.amount < BUCKET || stack.amount - BUCKET != amount) {
            failed = true;
            return;
        }
        source = stack;
        remaining = amount;
        debit = deduction;
    }

    private boolean consume() {
        if (source.amount != remaining + BUCKET) return false;
        try {
            debit.run();
        } finally {
            charged = source.amount == remaining;
        }
        return charged;
    }

    public boolean place(World world, int x, int y, int z, Block block, Predicate<Cell> write) {
        if (filled || failed) return false;
        if (source == null || debit == null) {
            failed = true;
            return false;
        }
        try {
            return work.replace(
                world,
                x,
                y,
                z,
                this::consume,
                write,
                (actual, metadata) -> charged
                    && (actual == block || block == Blocks.water && actual == Blocks.flowing_water && metadata == 0));
        } finally {
            if (work.applied()) {
                filled = true;
                clear();
            } else {
                refund();
            }
        }
    }

    private void refund() {
        if (source == null) return;
        failed = true;
        if (charged) source.amount += BUCKET;
        clear();
    }

    private void clear() {
        source = null;
        charged = false;
        debit = null;
    }
}
