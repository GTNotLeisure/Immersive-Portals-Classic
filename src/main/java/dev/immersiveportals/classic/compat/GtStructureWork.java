package dev.immersiveportals.classic.compat;

import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;

import com.gtnewhorizon.gtnhlib.util.ServerThreadUtil;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureWalker;

import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.GtStructurePlan.Cut;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;

public class GtStructureWork {

    private final GtStructures structure;
    private final Cut cut;
    private final MTEMultiBlockBase machine;
    private final GtOffsetScan check;
    private BaseMetaTileEntity base;
    private Cell controller;
    private PortalRegistry registry;
    private long revision;
    private Cell local;
    private Cell actual;
    private Chunk column;
    private Block block;
    private int metadata;
    private boolean failed;
    private boolean applied;
    private boolean closed;

    private GtStructureWork(GtStructures structure, MTEMultiBlockBase machine, GtOffsetScan check) {
        this.structure = structure;
        this.machine = machine;
        this.check = check;
        cut = structure.cut();
        if (!ServerThreadUtil.isCallingFromMinecraftThread()
            || !(machine.getBaseMetaTileEntity() instanceof BaseMetaTileEntity host)
            || !(host.getWorldObj() instanceof WorldServer server)) {
            failed = true;
            return;
        }
        base = host;
        controller = new Cell(server, host.xCoord, host.yCoord, host.zCoord);
        registry = PortalRegistry.get(server);
        revision = registry.revision();
        failed = !ready() || !structure.valid();
    }

    /*
     * Null preserves native behavior for a local machine. An invalid bound route must never fall back locally.
     */
    public static GtStructureWork begin(Object machine) {
        return begin(machine, null);
    }

    public static GtStructureWork begin(Object machine, GtOffsetScan check) {
        var structure = GtStructures.Controller.of(machine);
        return structure != null && structure.cut() != null && machine instanceof MTEMultiBlockBase controller
            ? new GtStructureWork(structure, controller, check)
            : null;
    }

    /*
     * Keep StructureLib's traversal order and pass the approved cell directly to each element.
     */
    public static <T> boolean build(IStructureDefinition<T> definition, T machine, ItemStack trigger, String piece,
        WorldServer world, ExtendedFacing facing, int x, int y, int z, int a, int b, int c, EntityPlayerMP player) {
        if (player == null) return false;
        var work = begin(machine);
        if (work == null) return false;
        try {
            if (!work.ready() || !work.controller.equals(new Cell(world, x, y, z))
                || !player.getUniqueID()
                    .equals(work.base.getOwnerUuid())
                || !Protection.allowEdit(player, world, x, y, z)) return false;
            definition.iterate(
                piece,
                world,
                facing,
                x,
                y,
                z,
                a,
                b,
                c,
                IStructureWalker.ignoreBlockUnloaded(
                    (element, source, px, py, pz, u, v, w) -> work
                        .place(element, machine, trigger, player, source, px, py, pz)));
            return work.ready();
        } finally {
            work.finish();
        }
    }

    private <T> boolean place(IStructureElement<T> element, T machine, ItemStack trigger, EntityPlayerMP player,
        World source, int x, int y, int z) {
        if (read(source, x, y, z) == null) return false;
        if (block != Blocks.air) return true;
        var world = actual.world();
        if (!player.capabilities.isCreativeMode || structure.builder(trigger) != player
            || !structure.sampled(cut, local, actual)
            || !Protection.allowItem(player, world, actual.x(), actual.z(), trigger)
            || !Protection.allowEdit(player, world, actual.x(), actual.y(), actual.z())
            || !writable(local)) return reject();
        /*
         * Native placement callbacks do not consistently report whether they changed a block.
         */
        element.placeBlock(machine, world, actual.x(), actual.y(), actual.z(), trigger);
        return ready();
    }

    public boolean ready() {
        return !failed && !closed
            && ServerThreadUtil.isCallingFromMinecraftThread()
            && registry.revision() == revision
            && (check == null ? structure.working(cut, base)
                : check.checking(machine, base) && structure.bound(cut, base))
            && machine.getBaseMetaTileEntity() == base
            && base.getMetaTileEntity() == machine;
    }

    private boolean reject() {
        failed = true;
        return false;
    }

    public Block offset(Object host, int x, int y, int z) {
        if (host != base || controller == null) {
            reject();
            return null;
        }
        return read(controller.world(), controller.x() + x, controller.y() + y, controller.z() + z);
    }

    public Block read(World world, int x, int y, int z) {
        applied = false;
        if (!ready() || controller.world() != world) {
            reject();
            return null;
        }
        local = new Cell(controller.world(), x, y, z);
        actual = structure.covers(cut, local) ? cut.opening()
            .resolve(local) : null;
        if (actual == null || !controller.permits(actual) || (column = resident()) == null) {
            reject();
            return null;
        }
        block = currentBlock();
        metadata = currentMetadata();
        return block;
    }

    public int metadata(Object host, int x, int y, int z) {
        if (host == base && local != null
            && local.x() == controller.x() + x
            && local.y() == controller.y() + y
            && local.z() == controller.z() + z
            && unchanged()) return metadata;
        return offset(host, x, y, z) == null ? 0 : metadata;
    }

    private Chunk resident() {
        return Cell.loadedColumn(actual.world(), actual.x() >> 4, actual.z() >> 4);
    }

    private Block currentBlock() {
        return column.getBlock(actual.x() & 15, actual.y(), actual.z() & 15);
    }

    private int currentMetadata() {
        return column.getBlockMetadata(actual.x() & 15, actual.y(), actual.z() & 15);
    }

    private boolean unchanged() {
        return ready() && actual != null
            && resident() == column
            && block == currentBlock()
            && metadata == currentMetadata();
    }

    private boolean current(Cell requested) {
        return local == requested && !applied && unchanged() && !capturing() && actual.tile() == null;
    }

    private boolean writable(Cell requested) {
        return current(requested) && !block.hasTileEntity(metadata)
            && controller.permits(actual)
            && actual.equals(
                cut.opening()
                    .resolve(requested))
            && current(requested);
    }

    /*
     * Check the same read and route again after input hatch callbacks.
     */
    public boolean replace(World world, int x, int y, int z, BooleanSupplier prepare, Predicate<Cell> write,
        BiPredicate<Block, Integer> accepted) {
        if (check != null) return reject();
        return commit(world, x, y, z, prepare, write, accepted);
    }

    private boolean commit(World world, int x, int y, int z, BooleanSupplier prepare, Predicate<Cell> write,
        BiPredicate<Block, Integer> accepted) {
        var requested = local;
        if (requested == null || requested.world() != world
            || requested.x() != x
            || requested.y() != y
            || requested.z() != z
            || !writable(requested)
            || !prepare.getAsBoolean()
            || !writable(requested)) return reject();
        boolean reported = false;
        try {
            reported = write.test(actual);
        } finally {
            if (resident() == column) {
                var result = currentBlock();
                int data = currentMetadata();
                applied = (result != block || data != metadata) && accepted.test(result, data);
            }
            failed |= !reported || !applied;
        }
        return !failed;
    }

    private boolean capturing() {
        return capturing(actual.world()) || check != null && capturing(controller.world());
    }

    private static boolean capturing(World world) {
        return world.captureBlockSnapshots || world.restoringBlockSnapshots || !world.capturedBlockSnapshots.isEmpty();
    }

    public boolean fillWater(World world, int x, int y, int z) {
        if (check == null || block != Blocks.air && block != Blocks.flowing_water) return reject();
        return commit(
            world,
            x,
            y,
            z,
            () -> actual.loadedWithNeighbors(),
            cell -> cell.loadedWithNeighbors() && cell.world()
                .setBlock(cell.x(), cell.y(), cell.z(), Blocks.water, 0, 3),
            (placed, data) -> (placed == Blocks.water || placed == Blocks.flowing_water) && data == 0);
    }

    /*
     * Only the checked element can accept the exact replacement from this callback.
     */
    protected boolean convertPortal(World world, int x, int y, int z, Block replacement) {
        if (check == null || block == null || replacement == null || replacement.hasTileEntity(0)) return reject();
        boolean opening = block == Blocks.water || block == Blocks.flowing_water;
        if (opening ? replacement.getMaterial() != Material.portal
            : block.getMaterial() != Material.portal || replacement != Blocks.water) return reject();
        if (!commit(
            world,
            x,
            y,
            z,
            () -> actual.loadedWithNeighbors() && structure.sampled(cut, local, actual),
            cell -> cell.loadedWithNeighbors() && cell.world()
                .setBlock(cell.x(), cell.y(), cell.z(), replacement, 0, 3),
            (placed, data) -> placed == replacement && data == 0)) return false;
        if (!ready() || capturing()
            || resident() != column
            || actual.tile() != null
            || !controller.permits(actual)
            || !actual.equals(
                cut.opening()
                    .resolve(local))
            || !structure.converted(cut, local, actual, block, metadata, replacement)
            || !ready()) return reject();
        return true;
    }

    public boolean applied() {
        return applied;
    }

    public boolean finish() {
        if (closed) return false;
        boolean valid = ready() && structure.valid();
        closed = true;
        if (!valid && ServerThreadUtil.isCallingFromMinecraftThread()) {
            if (check == null) structure.recheck(cut);
            else if (structure.cut() == cut) structure.scanned(revision, null, true);
        }
        return valid;
    }
}
