package dev.immersiveportals.classic.compat;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.alignment.IAlignment;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.science.gtnl.api.IStackVault;
import com.science.gtnl.common.machine.hatch.VaultPortHatch;

import cpw.mods.fml.common.Optional;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.GtStructures.Part;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Box3D;
import dev.immersiveportals.classic.server.PortalStreaming;
import gregtech.api.metatileentity.BaseMetaTileEntity;

public class GtStructurePlan {

    public record Cut(PortalStructure opening, ForgeDirection side, int layer) {}

    private record Volume(int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {

        private Volume(Cell origin, GtLayout layout) {
            this(
                origin.x() + layout.minX(),
                origin.x() + layout.maxX(),
                origin.y() + layout.minY(),
                origin.y() + layout.maxY(),
                origin.z() + layout.minZ(),
                origin.z() + layout.maxZ());
        }

        private boolean contains(Cell local) {
            return local.x() >= minX && local.x() <= maxX
                && local.y() >= minY
                && local.y() <= maxY
                && local.z() >= minZ
                && local.z() <= maxZ;
        }
    }

    private record Region(WorldServer world, int x, int z) {

        private Region(Cell cell) {
            this(cell.world(), cell.x() >> 4, cell.z() >> 4);
        }
    }

    private static class Column {

        private final Cell anchor;
        private final WeakReference<Chunk> original;
        private final List<Sample> samples = new ArrayList<>();
        private final List<Cell> clearance = new ArrayList<>();

        private Column(Cell anchor, Chunk chunk) {
            this.anchor = anchor;
            original = new WeakReference<>(chunk);
        }

        private Chunk current() {
            var chunk = Cell.loadedColumn(anchor.world(), anchor.x() >> 4, anchor.z() >> 4);
            return chunk == original.get() ? chunk : null;
        }

        private boolean valid(GtStructurePlan plan) {
            var chunk = current();
            if (chunk == null || !plan.controller.permits(anchor)) return false;
            for (var gap : clearance) {
                var block = chunk.getBlock(gap.x() & 15, gap.y(), gap.z() & 15);
                if (!block.isAir(gap.world(), gap.x(), gap.y(), gap.z()) || !plan.current()) return false;
            }
            for (var sample : samples) {
                if (!sample.valid(chunk, plan.owner, plan.grids) || !plan.current()) return false;
            }
            return true;
        }
    }

    private record Sample(Column column, Cell cell, Block block, int metadata, ChunkPosition key, TileEntity tile,
        Object machine, int variant, long generation, ForgeDirection facing) {

        private static Sample read(Column column, Cell cell, UUID owner, Object controller) {
            var chunk = column.current();
            if (chunk == null) return null;
            int x = cell.x() & 15, y = cell.y(), z = cell.z() & 15;
            var block = chunk.getBlock(x, y, z);
            int metadata = chunk.getBlockMetadata(x, y, z);
            var key = new ChunkPosition(x, y, z);
            var tile = chunk.chunkTileEntityMap.get(key);
            if (tile == null) {
                if (controller != null || block.hasTileEntity(metadata)) return null;
                return new Sample(column, cell, block, metadata, null, null, null, 0, 0, ForgeDirection.UNKNOWN);
            }
            if (!present(cell, tile)) return null;
            if (!(tile instanceof BaseMetaTileEntity part)) {
                if (controller != null || !accessible(tile, tile, owner, null)) return null;
                return new Sample(column, cell, block, metadata, key, tile, null, 0, 0, ForgeDirection.UNKNOWN);
            }
            var machine = part.getMetaTileEntity();
            if (machine == null || machine.getBaseMetaTileEntity() != part
                || controller != null && machine != controller
                || !accessible(part, owner)
                || !accessible(tile, machine, owner, null)
                || !(part instanceof Part tracked)) return null;
            return new Sample(
                column,
                cell,
                block,
                metadata,
                key,
                tile,
                machine,
                part.getMetaTileID(),
                tracked.ipclassic$partVersion(),
                part.getFrontFacing());
        }

        private static boolean present(Cell cell, TileEntity tile) {
            return !tile.isInvalid() && tile.getWorldObj() == cell.world()
                && tile.xCoord == cell.x()
                && tile.yCoord == cell.y()
                && tile.zCoord == cell.z();
        }

        private static boolean accessible(BaseMetaTileEntity part, UUID owner) {
            return part.canAccessData() && !part.privateAccess() && owner.equals(part.getOwnerUuid());
        }

        private static boolean accessible(TileEntity tile, Object participant, UUID owner, Map<Object, Integer> grids) {
            return !Mods.AppliedEnergistics.isModLoaded() || meAccess(tile, participant, owner, grids);
        }

        @Optional.Method(modid = Mods.Id.AE2)
        private static boolean meAccess(TileEntity tile, Object participant, UUID owner, Map<Object, Integer> grids) {
            return MeNetworkLinks.structureAccess(tile, participant, owner, grids);
        }

        private boolean valid(Chunk chunk, UUID owner, Map<Object, Integer> grids) {
            int x = cell.x() & 15, y = cell.y(), z = cell.z() & 15;
            if (block != chunk.getBlock(x, y, z) || metadata != chunk.getBlockMetadata(x, y, z)) return false;
            if (tile == null) return !block.hasTileEntity(metadata);
            if (tile != chunk.chunkTileEntityMap.get(key) || !present(cell, tile)) return false;
            if (!(tile instanceof BaseMetaTileEntity part)) return accessible(tile, tile, owner, grids);
            return bound(part, owner) && accessible(tile, machine, owner, grids);
        }

        private boolean bound(BaseMetaTileEntity part, UUID owner) {
            var current = part.getMetaTileEntity();
            return current != null && accessible(part, owner)
                && machine == current
                && current.getBaseMetaTileEntity() == part
                && variant == part.getMetaTileID()
                && part instanceof Part tracked
                && generation == tracked.ipclassic$partVersion()
                && facing == part.getFrontFacing();
        }
    }

    private final Cell controller;
    private final UUID owner;
    private final ExtendedFacing facing;
    private final Cut cut;
    private final Volume volume;
    private final PortalRegistry registry;
    private long revision;
    private long worldRevision;
    private final Map<Cell, Sample> samples = new HashMap<>();
    private final Map<Region, Column> regions = new HashMap<>();
    private final Map<Object, Integer> grids = new IdentityHashMap<>(2);

    private GtStructurePlan(Cell controller, UUID owner, ExtendedFacing facing, Cut cut, long revision, Volume volume) {
        this.controller = controller;
        this.owner = owner;
        this.facing = facing;
        this.cut = cut;
        this.volume = volume;
        registry = PortalRegistry.get(controller.world());
        this.revision = revision;
        worldRevision = PortalStreaming.tickets()
            .worldRevision();
    }

    /*
     * A native structure element can retire the opening or unload an already sampled world.
     */
    private boolean current() {
        if (!PortalConfig.useThroughPortals || registry.revision() != revision) return false;
        long worlds = PortalStreaming.tickets()
            .worldRevision();
        if (worldRevision == worlds) return true;
        for (var column : regions.values()) {
            if (column.current() == null) return false;
        }
        worldRevision = worlds;
        return true;
    }

    public Cut cut() {
        return cut;
    }

    /*
     * A sparse StructureLib shape can leave working cells empty. An offset-only scan has no such bounds.
     */
    public boolean covers(Cell local) {
        return controller.world() == local.world()
            && (volume == null ? samples.containsKey(local) : volume.contains(local));
    }

    /*
     * Reuse the controller sample for each working cell. Full hatch and grid checks bracket the operation.
     */
    public boolean controls(BaseMetaTileEntity base) {
        var sample = samples.get(controller);
        if (sample == null || sample.tile != base || !Sample.present(controller, base)) return false;
        var chunk = sample.column.current();
        return chunk != null && chunk.chunkTileEntityMap.get(sample.key) == base
            && sample.bound(base, owner)
            && orientation(base) == facing
            && current();
    }

    public boolean refresh(PortalRegistry registry) {
        if (this.registry != registry) return false;
        long version = registry.revision();
        var opening = cut.opening();
        var face = opening.face();
        var group = face.group();
        if (!registry.current(face)) return false;
        var portal = face.portal();
        if (isolated(registry, group, controller.world().provider.dimensionId, portal.bounds())
            && isolated(registry, group, Integer.parseInt(portal.targetDimension()), portal.exitBounds())) {
            if (!opening.active()) return false;
        } else {
            for (var column : regions.values()) {
                if (column.anchor.world() != controller.world()) continue;
                for (var entry : column.clearance) {
                    if (opening.resolve(entry) == null) return false;
                }
            }
        }
        if (registry.revision() != version) return false;
        revision = version;
        return true;
    }

    private static boolean isolated(PortalRegistry registry, PortalGroup group, int dimension, Box3D bounds) {
        /*
         * Include the adjacent block center and the full 1.25-block search around it in either direction.
         */
        double radius = bounds.halfExtents()
            .length() + 2.5;
        for (var candidate : registry.nearby(dimension, bounds.center(), radius)) {
            if (candidate.group() != group) return false;
        }
        return true;
    }

    /*
     * GTNL compares the bound controller by identity before withdrawing the hatch from the ME network.
     */
    @Optional.Method(modid = Mods.Id.GTNL)
    public static void releaseVault(Object controller, List<GtStructurePlan> plans) {
        if (!(controller instanceof IStackVault vault)) return;
        /*
         * An ME notification can reenter the controller and replace the active set of plans.
         */
        for (var plan : List.copyOf(plans)) {
            for (var sample : plan.samples.values()) {
                if (sample.machine() instanceof VaultPortHatch hatch) VaultPortHatch.updateBinding(vault, hatch, null);
            }
        }
    }

    public Cell actual(Cell local) {
        if (!current()) return null;
        var sample = samples.get(local);
        if (sample == null) return null;
        var chunk = sample.column.current();
        return chunk != null && sample.valid(chunk, owner, null) && current() ? sample.cell : null;
    }

    /*
     * Other pieces may share this sample. Preserve their original column and every unrelated cell.
     */
    protected boolean converted(Cell local, Cell actual, Block original, int metadata, Block replacement) {
        var old = samples.get(local);
        if (old == null) return true;
        if (old.tile != null || !old.cell.equals(actual)
            || old.block != original
            || old.metadata != metadata
            || !current()) return false;
        var next = Sample.read(old.column, actual, owner, null);
        if (next == null || next.tile != null || next.block != replacement || next.metadata != 0 || !current())
            return false;
        var entries = old.column.samples;
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i) != old) continue;
            entries.set(i, next);
            samples.put(local, next);
            return true;
        }
        return false;
    }

    public boolean valid() {
        if (!PortalConfig.useThroughPortals || !(controller.tile() instanceof BaseMetaTileEntity part)
            || PortalRegistry.get(controller.world()) != registry
            || orientation(part) != facing
            || !current()) return false;
        try {
            for (var region : regions.values()) {
                if (!region.valid(this)) return false;
            }
            return current();
        } finally {
            // Never reuse a permission decision across ticks, native element callbacks or failed checks.
            if (!grids.isEmpty()) grids.clear();
        }
    }

    private static ExtendedFacing orientation(BaseMetaTileEntity part) {
        return part.getMetaTileEntity() instanceof IAlignment alignment ? alignment.getExtendedFacing()
            : ExtendedFacing.of(part.getFrontFacing());
    }

    public static GtStructurePlan dynamic(Cell controller, BaseMetaTileEntity base, UUID owner, Cut cut,
        long revision) {
        var plan = new GtStructurePlan(controller, owner, orientation(base), cut, revision, null);
        return plan.remember(controller, controller, base.getMetaTileEntity()) ? plan : null;
    }

    public GtOffsetScan.Read observe(Cell local, Cell actual) {
        if (!current()) return null;
        var sample = samples.get(local);
        if (sample == null) {
            if (!remember(local, actual, null)) return null;
            sample = samples.get(local);
        } else {
            var chunk = sample.column.current();
            if (chunk == null || !actual.equals(sample.cell) || !sample.valid(chunk, owner, null)) return null;
        }
        return current() ? new GtOffsetScan.Read(sample.cell, sample.block, sample.metadata, sample.tile) : null;
    }

    public Cell exit(Cell entry) {
        if (!current() || !clear(entry) || admit(entry.step(cut.side(), -1)) == null) return null;
        var exit = cut.opening()
            .resolve(entry);
        if (exit == null || admit(exit) == null
            || !clear(
                exit.step(
                    cut.opening()
                        .outgoing(),
                    -1)))
            return null;
        return exit;
    }

    private Column admit(Cell cell) {
        if (cell.y() < 0 || cell.y() > 255) return null;
        var region = new Region(cell);
        var column = regions.get(region);
        if (column != null) return column;
        var chunk = Cell.loadedColumn(region.world(), region.x(), region.z());
        if (chunk == null || !controller.permits(cell)) return null;
        column = new Column(cell, chunk);
        regions.put(region, column);
        return column;
    }

    private boolean clear(Cell gap) {
        var column = admit(gap);
        if (column == null) return false;
        column.clearance.add(gap);
        return true;
    }

    private boolean remember(Cell local, Cell actual, Object machine) {
        if (!current() || !cut.opening()
            .onExpectedSide(local)) return false;
        var column = admit(actual);
        if (column == null) return false;
        var sample = Sample.read(column, actual, owner, machine);
        if (sample == null || !current()) return false;
        var previous = samples.putIfAbsent(local, sample);
        if (previous == null) column.samples.add(sample);
        return previous == null || previous.cell.equals(actual);
    }

    public static GtStructurePlan capture(Cell controller, UUID owner, Object machine, GtLayout layout, Cut cut,
        long revision) {
        var plan = new GtStructurePlan(
            controller,
            owner,
            layout.facing(),
            cut,
            revision,
            new Volume(controller, layout));
        if (!plan.remember(controller, controller, machine)) return null;
        var side = cut.side();
        if (side == ForgeDirection.UNKNOWN) return null;
        var outgoing = cut.opening()
            .outgoing();
        int layer = cut.layer();
        // Cover the complete cut even for sparse parts. A section wholly on the far side still needs a clear
        // route through its projected footprint. Never ask a chunk provider for the hidden local continuation.
        int width = side.offsetX == 0 ? layout.maxX() - layout.minX() + 1 : 1;
        int height = side.offsetY == 0 ? layout.maxY() - layout.minY() + 1 : 1;
        int depth = side.offsetZ == 0 ? layout.maxZ() - layout.minZ() + 1 : 1;
        if (width <= 0 || height <= 0 || depth <= 0) return null;
        /*
         * One axis has length one. Grow only as entries pass the full reciprocal check.
         */
        long area = (long) width * height * depth;
        var ordered = area <= layout.size() && area <= 65_536 ? new ArrayList<Cell>() : null;
        var sparse = ordered == null ? new HashMap<Cell, Cell>() : null;
        var corner = layout.corner(controller, side, layer + 1);
        for (int x = 0; x < width; x++) {
            for (int y = 0; y < height; y++) {
                for (int z = 0; z < depth; z++) {
                    var entry = new Cell(corner.world(), corner.x() + x, corner.y() + y, corner.z() + z);
                    var exit = plan.exit(entry);
                    if (exit == null) return null;
                    if (ordered != null) ordered.add(exit);
                    else sparse.put(entry, exit);
                }
            }
        }
        for (var row : layout.rows()) {
            for (int i = 0; i < row.length(); i++) {
                var local = layout.at(controller, row, i);
                int distance = (local.x() - controller.x()) * side.offsetX + (local.y() - controller.y()) * side.offsetY
                    + (local.z() - controller.z()) * side.offsetZ
                    - layer;
                var actual = local;
                if (distance > 0) {
                    Cell exit;
                    if (ordered != null) {
                        int x = side.offsetX == 0 ? local.x() - corner.x() : 0;
                        int y = side.offsetY == 0 ? local.y() - corner.y() : 0;
                        int z = side.offsetZ == 0 ? local.z() - corner.z() : 0;
                        if (x < 0 || x >= width || y < 0 || y >= height || z < 0 || z >= depth) return null;
                        exit = ordered.get((x * height + y) * depth + z);
                    } else {
                        exit = sparse.get(local.step(side, 1 - distance));
                        if (exit == null) return null;
                    }
                    actual = distance == 1 ? exit : exit.step(outgoing, distance - 1);
                }
                if (!plan.remember(local, actual, controller.equals(local) ? machine : null)) return null;
            }
        }
        return plan;
    }
}
