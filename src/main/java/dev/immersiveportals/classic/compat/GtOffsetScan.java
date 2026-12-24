package dev.immersiveportals.classic.compat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure;
import dev.immersiveportals.classic.api.PortalStructure.Cell;
import dev.immersiveportals.classic.compat.GtStructurePlan.Cut;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.portal.StructureDamage;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;

public class GtOffsetScan implements AutoCloseable {

    public record Read(Cell cell, Block block, int metadata, TileEntity tile) {

        public boolean air() {
            return cell != null && block.isAir(cell.world(), cell.x(), cell.y(), cell.z());
        }

        public byte light() {
            if (cell == null || !(block.getUseNeighborBrightness() ? cell.loadedWithNeighbors() : cell.loaded()))
                return 0;
            return (byte) (cell.world()
                .getLightBrightness(cell.x(), cell.y(), cell.z()) * 15);
        }

        public boolean sky() {
            return cell == null || !cell.loaded()
                || cell.world()
                    .canBlockSeeTheSky(cell.x(), cell.y(), cell.z());
        }
    }

    private record Plane(PortalFace face, ForgeDirection side, int layer) {

        private int depth(Cell controller, Cell local) {
            return (local.x() - controller.x()) * side.offsetX + (local.y() - controller.y()) * side.offsetY
                + (local.z() - controller.z()) * side.offsetZ
                - layer;
        }
    }

    private static final ThreadLocal<GtOffsetScan> ACTIVE = new ThreadLocal<>();
    private static final Read MISSING = new Read(null, Blocks.air, 0, null);

    private final GtOffsetScan previous;
    private final MTEMultiBlockBase machine;
    private final IGregTechTileEntity base;
    private final GtStructures structure;
    private Cell controller;
    private Vec3D center;
    private UUID owner;
    private PortalRegistry registry;
    private long revision;
    private boolean disabled;
    private int declarations;
    private boolean reading;
    private boolean blocked;
    private boolean submitted;
    private GtStructureWork water;
    private Set<Cell> localReads;
    private List<PortalFace> candidates;
    private Plane selected;
    private GtStructurePlan plan;
    private Map<Cell, Cell> exits;
    private int minU;
    private int maxU;
    private int minV;
    private int maxV;
    private double radius;

    private GtOffsetScan(MTEMultiBlockBase machine, IGregTechTileEntity base, GtStructures structure) {
        this.machine = machine;
        this.base = base;
        this.structure = structure;
        previous = ACTIVE.get();
        StructureDamage.clear();
        ACTIVE.set(this);
    }

    public static GtOffsetScan begin(MTEMultiBlockBase machine, IGregTechTileEntity base, GtStructures structure) {
        return new GtOffsetScan(machine, base, structure);
    }

    public boolean checking(Object machine, Object base) {
        return ACTIVE.get() == this && this.machine == machine
            && this.base == base
            && declarations == 0
            && !blocked
            && !disabled;
    }

    /*
     * Keep conditional writes in the same scan until GT publishes mMachine.
     */
    public static Block waterBlock(World world, int x, int y, int z, Object machine) {
        var scan = ACTIVE.get();
        if (scan == null || scan.machine != machine || !(world instanceof WorldServer)) return world.getBlock(x, y, z);
        if (scan.blocked) return Blocks.bedrock;
        if (scan.water == null && scan.structure.cut() == null)
            return scan.structure.protectsBuild() ? Blocks.bedrock : world.getBlock(x, y, z);
        if (scan.reading || !scan.checking(machine, scan.base)) return Blocks.bedrock;
        scan.reading = true;
        try {
            if (scan.water == null) scan.water = GtStructureWork.begin(machine, scan);
            var block = scan.water == null ? null : scan.water.read(world, x, y, z);
            if (block != null) return block;
            scan.deny();
            return Blocks.bedrock;
        } finally {
            scan.reading = false;
        }
    }

    public static boolean fillWater(World world, int x, int y, int z, Block block, int metadata, int flags,
        Object machine) {
        return place(world, x, y, z, block, metadata, flags, machine, false);
    }

    public static boolean convertPortal(World world, int x, int y, int z, Block block, int metadata, int flags,
        Object machine) {
        return place(world, x, y, z, block, metadata, flags, machine, true);
    }

    private static boolean place(World world, int x, int y, int z, Block block, int metadata, int flags, Object machine,
        boolean portal) {
        var scan = ACTIVE.get();
        if (scan == null || scan.machine != machine || !(world instanceof WorldServer))
            return world.setBlock(x, y, z, block, metadata, flags);
        if (scan.blocked) return false;
        if (scan.water == null && scan.structure.cut() == null)
            return !scan.structure.protectsBuild() && world.setBlock(x, y, z, block, metadata, flags);
        if (scan.reading || !scan.checking(machine, scan.base)) return false;
        scan.reading = true;
        try {
            if (scan.water != null && metadata == 0
                && flags == 3
                && (portal ? scan.water.convertPortal(world, x, y, z, block)
                    : block == Blocks.water && scan.water.fillWater(world, x, y, z)))
                return true;
            scan.deny();
            return false;
        } finally {
            scan.reading = false;
        }
    }

    /*
     * Pause routing only inside callbacks with coordinates resolved by StructureLib.
     */
    public static GtOffsetScan declare(Object machine) {
        var scan = ACTIVE.get();
        if (scan == null || scan.machine != machine || scan.disabled) return null;
        if (scan.plan != null || scan.blocked) scan.submit();
        scan.declarations++;
        StructureDamage.clear();
        return scan;
    }

    public void resume() {
        StructureDamage.clear();
        if (--declarations != 0 || blocked || plan != null || localReads == null || localReads.isEmpty()) return;
        var cut = structure.cut();
        if (cut != null && !select((BaseMetaTileEntity) base, cut)) deny();
    }

    private boolean initialize(BaseMetaTileEntity host) {
        if (!PortalConfig.useThroughPortals || !(host.getWorldObj() instanceof WorldServer world)
            || host.getMetaTileEntity() != machine
            || machine.getBaseMetaTileEntity() != host
            || host.getFrontFacing() == ForgeDirection.UNKNOWN
            || !host.canAccessData()
            || host.privateAccess()) return false;
        owner = host.getOwnerUuid();
        if (owner == null) return false;
        controller = new Cell(world, host.xCoord, host.yCoord, host.zCoord);
        if (controller.tile() != host) return false;
        registry = PortalRegistry.get(world);
        revision = registry.revision();
        if (registry.groups()
            .isEmpty()) return false;
        center = new Vec3D(controller.x() + 0.5, controller.y() + 0.5, controller.z() + 0.5);
        localReads = new HashSet<>();
        return true;
    }

    public static Read read(Object tile, int x, int y, int z, boolean block) {
        var scan = ACTIVE.get();
        if (scan == null || scan.disabled
            || scan.declarations != 0
            || scan.reading
            || tile != scan.base
            || !(tile instanceof BaseMetaTileEntity host)) return null;
        StructureDamage.clear();
        scan.reading = true;
        try {
            if (scan.controller == null) {
                // Addons may look for a hatch, metadata or empty space before their first casing.
                if (!scan.initialize(host)) {
                    scan.disabled = true;
                    return null;
                }
            }
            var origin = scan.controller;
            if (x < -30000000 || x >= 30000000 || z < -30000000 || z >= 30000000 || Math.abs((long) y) > 30000000)
                return scan.deny();
            var local = new Cell(origin.world(), x, y, z);
            var result = scan.sample(host, local);
            if (block && result != null) {
                // Before selecting a cut, a substituted air result represents an unavailable local cell.
                StructureDamage.expect(result.block(), local, scan.plan == null ? null : result.cell());
            }
            return result;
        } finally {
            scan.reading = false;
        }
    }

    private Read sample(BaseMetaTileEntity host, Cell local) {
        if (blocked || registry.revision() != revision
            || controller.tile() != host
            || host.getMetaTileEntity() != machine) return deny();
        var bound = structure.cut();
        if (plan == null && bound != null && !select(host, bound)) return deny();
        if (submitted && (plan == null || plan.cut() != bound)) return deny();
        var plane = findPlane(local);
        if (blocked || plane != null && selected != null
            && (plane.face()
                .group()
                != selected.face()
                    .group()
                || plane.face()
                    .role()
                    != selected.face()
                        .role()
                || plane.side() != selected.side()
                || plane.layer() != selected.layer()))
            return deny();
        if (plan == null) {
            if (plane == null) {
                localReads.add(local);
                // Preserve GT's unloaded defaults during local size probes. A later cut must validate every probe.
                return local.loaded() ? null : new Read(local, Blocks.air, 0, null);
            }
            int depth = plane.depth(controller, local);
            var edge = local.step(plane.side(), -depth);
            var opening = PortalStructure.open(edge, plane.side(), owner);
            if (opening == null || opening.face()
                .group()
                != plane.face()
                    .group()
                || opening.face()
                    .role()
                    != plane.face()
                        .role())
                return deny();
            if (!select(host, new Cut(opening, plane.side(), plane.layer()))) return deny();
        }
        int depth = selected.depth(controller, local);
        var actual = local;
        if (depth > 0) {
            if (plane == null) return deny();
            var entry = local.step(selected.side(), 1 - depth);
            var exit = exit(entry);
            if (exit == null) return deny();
            actual = exit.step(
                plan.cut()
                    .opening()
                    .outgoing(),
                depth - 1);
        }
        var read = plan.observe(local, actual);
        return read == null ? deny() : read;
    }

    private boolean select(BaseMetaTileEntity host, Cut cut) {
        if (!structure.permitsLayer(cut.side(), cut.layer()) || registry.revision() != revision
            || controller.tile() != host
            || host.getMetaTileEntity() != machine) return false;
        selected = new Plane(
            cut.opening()
                .face(),
            cut.side(),
            cut.layer());
        plan = GtStructurePlan.dynamic(controller, host, owner, cut, revision);
        if (plan == null) return false;
        exits = new HashMap<>();
        /*
         * A later discovery must never reinterpret a block already read in the controller world.
         */
        for (var earlier : localReads) {
            if (selected.depth(controller, earlier) > 0 || plan.observe(earlier, earlier) == null) return false;
        }
        localReads.clear();
        return true;
    }

    private Read deny() {
        blocked = true;
        return MISSING;
    }

    private Plane findPlane(Cell local) {
        double x = local.x() - controller.x(), y = local.y() - controller.y(), z = local.z() - controller.z();
        double distance = x * x + y * y + z * z;
        if (candidates == null || radius * radius < distance) {
            radius = Math.max(8, Math.max(radius * 2, Math.sqrt(distance) + 1));
            candidates = new ArrayList<>();
            for (var face : structure.nearby(registry, controller.world().provider.dimensionId, center, radius)) {
                if (GtStructures.eligible(face, owner)) candidates.add(face);
            }
        }
        if (candidates.isEmpty()) return null;
        Plane result = null;
        for (var side : ForgeDirection.VALID_DIRECTIONS) {
            int extent = (int) (x * side.offsetX + y * side.offsetY + z * side.offsetZ);
            if (extent <= 0) continue;
            var first = local.step(side, -extent);
            for (var face : candidates) {
                int layer = GtStructures.layer(face, side, first, extent);
                if (layer < 0 || layer >= extent) continue;
                if (result != null) {
                    blocked = true;
                    return null;
                }
                result = new Plane(face, side, layer);
            }
        }
        return result;
    }

    // Expand the rectangle as native size probes discover it. Even unvisited holes must fit through the same gate.
    private Cell exit(Cell entry) {
        var existing = exits.get(entry);
        if (existing != null) return existing;
        var side = selected.side();
        int u = side.offsetX != 0 ? entry.z() : entry.x();
        int v = side.offsetY != 0 ? entry.z() : entry.y();
        if (exits.isEmpty()) {
            minU = maxU = u;
            minV = maxV = v;
            if (!expand(entry, u, u, v, v)) return null;
        } else {
            // Validate each newly exposed strip once, even when a controller probes one cell per step.
            if (u < minU && !expand(entry, u, minU - 1, minV, maxV)) return null;
            if (u > maxU && !expand(entry, maxU + 1, u, minV, maxV)) return null;
            minU = Math.min(minU, u);
            maxU = Math.max(maxU, u);
            if (v < minV && !expand(entry, minU, maxU, v, minV - 1)) return null;
            if (v > maxV && !expand(entry, minU, maxU, maxV + 1, v)) return null;
            minV = Math.min(minV, v);
            maxV = Math.max(maxV, v);
        }
        return exits.get(entry);
    }

    private boolean expand(Cell entry, int firstU, int lastU, int firstV, int lastV) {
        var side = selected.side();
        for (int u = firstU; u <= lastU; u++) {
            for (int v = firstV; v <= lastV; v++) {
                int x = side.offsetX == 0 ? u : entry.x();
                int y = side.offsetY == 0 ? v : entry.y();
                int z = side.offsetX != 0 ? u : side.offsetY != 0 ? v : entry.z();
                var cell = new Cell(entry.world(), x, y, z);
                var exit = plan.exit(cell);
                if (exit == null) return false;
                exits.put(cell, exit);
            }
        }
        return true;
    }

    private void submit() {
        if (!submitted && registry != null) {
            structure.scanned(revision, plan, blocked);
            submitted = true;
        }
    }

    public boolean finish() {
        if (submitted && (blocked || plan == null || structure.cut() != plan.cut())) {
            structure.scanned(revision, null, true);
            return false;
        }
        submit();
        if (water != null) return water.finish() && !blocked;
        return !blocked && structure.valid();
    }

    @Override
    public void close() {
        StructureDamage.clear();
        if (previous == null) ACTIVE.remove();
        else ACTIVE.set(previous);
    }
}
