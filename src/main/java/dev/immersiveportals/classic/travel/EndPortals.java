package dev.immersiveportals.classic.travel;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.block.BlockEndPortalFrame;
import net.minecraft.init.Blocks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntityEndPortal;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;

import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.geom.AnnulusShape;
import dev.immersiveportals.classic.core.geom.RectShape;
import dev.immersiveportals.classic.core.math.Frame3D;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSpec;
import dev.immersiveportals.classic.server.PortalStreaming;
import dev.immersiveportals.classic.travel.NetherFrame.Cell;

public class EndPortals {

    public static final double HEIGHT = 0.8125;

    private static final int TIMEOUT = 400;
    private static final int MAX_PENDING = 1024;
    private static final int MAX_REQUESTS = 32;
    private static final Map<Seed, Integer> PENDING = new LinkedHashMap<>();
    private static final ArrayDeque<Request> REQUESTS = new ArrayDeque<>();
    private static EndLanding search;
    private static Request registering;

    private record Seed(WorldServer world, Cell cell) {}

    private record Request(WorldServer world, Cell center, Map<Cell, TileEntityEndPortal> opening, int started) {

        private boolean available(boolean converted) {
            int radius = world.provider.dimensionId == 1 ? 2 : 1;
            if (!FrameChanges.available(world, center.add(-radius, 0, -radius), center.add(radius, 0, radius))
                || !frame(world, center, true)) return false;
            for (var entry : opening.entrySet()) {
                var cell = entry.getKey();
                if (converted ? !marked(world, cell) : FrameChanges.portalTile(world, cell) != entry.getValue())
                    return false;
            }
            return true;
        }

        private PortalGroup group(Vec3D exit) {
            boolean fountain = world.provider.dimensionId == 1;
            var centerPoint = origin(center);
            var frame = new Frame3D(centerPoint, Vec3D.UNIT_X, Vec3D.UNIT_Z.negate());
            var spec = new PortalSpec(
                UUID.randomUUID(),
                GroupRole.PRIMARY,
                centerPoint,
                frame.orientation(),
                fountain ? AnnulusShape.centered(5, 5, 0.24) : RectShape.centered(3, 3),
                fountain ? "0" : "1",
                exit,
                Quat.IDENTITY,
                1,
                PortalFlags.DEFAULTS | PortalFlags.FRAME_BOUND | PortalFlags.END_FRAME,
                null);
            return new PortalGroup(world.provider.dimensionId, spec, false, false);
        }
    }

    private EndPortals() {}

    public static void reset() {
        PENDING.clear();
        REQUESTS.clear();
        closeSearch();
    }

    private static void closeSearch() {
        if (search == null) return;
        var current = search;
        search = null;
        current.close();
    }

    public static void queue(World world, int x, int y, int z) {
        if (!PortalConfig.endPortals || !(world instanceof WorldServer server)
            || world.isRemote
            || world.restoringBlockSnapshots
            || !PortalStreaming.tickets()
                .isLive(server)
            || FrameChanges.restoringPortal(server, x, y, z)
            || PENDING.size() >= MAX_PENDING
            || !DimensionManager.isDimensionRegistered(1)) return;
        int dim = world.provider.dimensionId;
        if ((dim == 0 || dim == 1) && world.getBlock(x, y, z) == Blocks.end_portal) PENDING.put(
            new Seed(server, new Cell(x, y, z)),
            server.func_73046_m()
                .getTickCounter());
    }

    public static boolean pending(World world, int x, int y, int z) {
        if (!(world instanceof WorldServer server) || !PortalConfig.endPortals
            || REQUESTS.isEmpty() && PENDING.isEmpty()
            || !FrameChanges.writable(server)
            || !DimensionManager.isDimensionRegistered(1)) return false;
        int tick = server.func_73046_m()
            .getTickCounter();
        var cell = new Cell(x, y, z);
        for (var entry : REQUESTS) {
            if (entry.world() != world || tick - entry.started() >= TIMEOUT) continue;
            var tile = entry.opening()
                .get(cell);
            if (tile != null && FrameChanges.portalTile(server, cell) == tile) return entry.available(false);
        }
        var seed = new Seed(server, cell);
        if (!PENDING.containsKey(seed)) return false;
        return admit(seed, tick);
    }

    public static void tick(MinecraftServer server, PortalRegistry registry) {
        if (REQUESTS.isEmpty() && PENDING.isEmpty()) return;
        if (!PortalConfig.endPortals || !DimensionManager.isDimensionRegistered(1)) {
            reset();
            return;
        }
        int tick = server.getTickCounter();
        for (int i = 0; i < 32 && !PENDING.isEmpty(); i++) {
            var seed = PENDING.keySet()
                .iterator()
                .next();
            if (!admit(seed, tick)) PENDING.remove(seed);
        }
        while (!REQUESTS.isEmpty() && tick - REQUESTS.getFirst()
            .started() >= TIMEOUT) {
            REQUESTS.removeFirst();
            closeSearch();
        }
        var entry = REQUESTS.peekFirst();
        if (entry == null) return;
        boolean finished = true;
        try {
            finished = step(entry, registry);
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.error("Failed to convert an End portal near {}", entry.center(), failure);
        } finally {
            if (finished && REQUESTS.peekFirst() == entry) {
                REQUESTS.removeFirst();
                closeSearch();
            }
        }
    }

    private static boolean admit(Seed seed, int tick) {
        var started = PENDING.get(seed);
        if (started == null || tick - started >= TIMEOUT || REQUESTS.size() >= MAX_REQUESTS) return false;
        try {
            var found = locate(seed, started);
            if (found == null) return false;
            for (var cell : found.opening()
                .keySet()) PENDING.remove(new Seed(seed.world(), cell));
            REQUESTS.addLast(found);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            ImmersivePortals.LOG.error("Failed to check an End portal near {}", seed.cell(), failure);
            return false;
        }
    }

    private static Request locate(Seed seed, int started) {
        var world = seed.world();
        if (!FrameChanges.writable(world) || !FrameChanges.vanillaPortal(world, seed.cell())) return null;
        boolean fountain = world.provider.dimensionId == 1;
        int radius = fountain ? 2 : 1;
        for (int dx = -radius; dx <= radius; dx++) {
            nextCenter: for (int dz = -radius; dz <= radius; dz++) {
                if (!inside(fountain, dx, dz)) continue;
                var center = seed.cell()
                    .add(dx, 0, dz);
                if (!frame(world, center, true)) continue;
                var opening = new LinkedHashMap<Cell, TileEntityEndPortal>();
                for (int i = -radius; i <= radius; i++) {
                    for (int j = -radius; j <= radius; j++) {
                        if (!inside(fountain, i, j)) continue;
                        var cell = center.add(i, 0, j);
                        var created = PENDING.get(new Seed(world, cell));
                        if (created == null || created != started) continue nextCenter;
                        var tile = FrameChanges.portalTile(world, cell);
                        if (tile == null) continue nextCenter;
                        opening.put(cell, tile);
                    }
                }
                var found = new Request(world, center, opening, started);
                if (found.available(false)) return found;
            }
        }
        return null;
    }

    private static boolean inside(boolean fountain, int x, int z) {
        int distance = x * x + z * z;
        return !fountain || distance > 0 && distance <= 6;
    }

    private static boolean step(Request entry, PortalRegistry registry) {
        var source = entry.world();
        int id = 1 - source.provider.dimensionId;
        if (!DimensionManager.isDimensionRegistered(id) || !entry.available(false)
            || search != null && !search.active()) return true;
        var target = PortalStreaming.tickets()
            .prepareWorld(id);
        if (target == null) return false;
        if (target.provider.dimensionId != id || !FrameChanges.writable(target)) return true;
        if (search == null) {
            var anchor = id == 1 ? target.getEntrancePortalLocation() : target.getSpawnPoint();
            if (anchor == null) return true;
            search = new EndLanding(target, anchor);
        }
        if (!search.step()) return false;
        var plan = search.plan();
        if (plan == null || !entry.available(false)) return true;
        var group = entry.group(plan.exit());
        if (MinecraftForge.EVENT_BUS.post(new PortalFrameEvent(source, target, group, plan.additions()))
            || !PortalConfig.endPortals
            || !entry.available(false)
            || search == null
            || !plan.equals(search.plan())) return true;
        try (var changes = new FrameChanges()) {
            if (!changes.placeObsidian(target, plan.additions()) || !entry.available(false)) return true;
            for (var cell : entry.opening()
                .entrySet()) {
                if (!changes.replacePortal(source, cell.getKey(), cell.getValue())) return true;
            }
            var checked = search == null ? null : search.plan();
            if (checked == null || !plan.floor()
                .equals(checked.floor())
                || !checked.additions()
                    .isEmpty()
                || !PortalConfig.endPortals
                || !entry.available(true)
                || !changes.intact()) return true;
            var outer = registering;
            registering = entry;
            try {
                registry.create(group);
            } finally {
                registering = outer;
            }
            if (registry.find(group.id()) == group) {
                changes.commit();
                ImmersivePortals.LOG
                    .info("Linked End portal in {} at {} to {}", group.dimension(), entry.center(), plan.exit());
            }
        }
        return true;
    }

    private static Vec3D origin(Cell center) {
        return new Vec3D(center.x() + 0.5, center.y() + HEIGHT, center.z() + 0.5);
    }

    public static boolean intact(PortalGroup group, NetherFrame surface) {
        var world = DimensionManager.getWorld(surface.dimension());
        if (!FrameChanges.writable(world)) return true;
        var origin = group.primary()
            .origin();
        var center = new Cell(
            MathHelper.floor_double(origin.x()),
            MathHelper.floor_double(origin.y()),
            MathHelper.floor_double(origin.z()));
        if (!frame(world, center, false) || surface.opening()
            .size() != (surface.dimension() == 1 ? 20 : 9)) return false;
        for (var cell : surface.opening()) {
            if (cell.y() < 0 || cell.y() >= 256) return false;
            var column = PortalStructure.Cell.loadedColumn(world, cell.x() >> 4, cell.z() >> 4);
            if (column != null && (column.getBlock(cell.x() & 15, cell.y(), cell.z() & 15) != NetherPortals.light()
                || column.getBlockMetadata(cell.x() & 15, cell.y(), cell.z() & 15) != PortalLight.END)) return false;
        }
        return true;
    }

    public static void clear(NetherFrame surface) {
        var world = DimensionManager.getWorld(surface.dimension());
        if (!FrameChanges.writable(world)) return;
        for (var cell : surface.opening()) {
            if (registering != null && registering.world() == world
                && registering.opening()
                    .containsKey(cell))
                continue;
            if (cell.loaded(world) && !NetherPortals.ownsLight(world, cell, PortalLight.END) && marked(world, cell))
                cell.set(world, Blocks.air);
        }
    }

    private static boolean marked(WorldServer world, Cell cell) {
        return FrameChanges.matches(world, cell, NetherPortals.light(), PortalLight.END);
    }

    private static boolean frame(WorldServer world, Cell center, boolean loaded) {
        int x = center.x(), y = center.y(), z = center.z();
        if (y < 0 || y >= 256) return false;
        if (world.provider.dimensionId == 0) {
            for (int i = -1; i <= 1; i++) {
                if (!eye(world, x + i, y, z - 2, loaded) || !eye(world, x + i, y, z + 2, loaded)
                    || !eye(world, x - 2, y, z + i, loaded)
                    || !eye(world, x + 2, y, z + i, loaded)) return false;
            }
            return true;
        }
        if (world.provider.dimensionId != 1 || y < 1 || y > 252) return false;
        for (int i = 0; i <= 3; i++) if (!bedrock(world, x, y + i, z, loaded)) return false;
        for (int i = -3; i <= 3; i++) {
            for (int j = -3; j <= 3; j++) {
                int distance = i * i + j * j;
                if (distance <= 12 && !bedrock(world, x + i, distance <= 6 ? y - 1 : y, z + j, loaded)) return false;
            }
        }
        return true;
    }

    private static boolean bedrock(WorldServer world, int x, int y, int z, boolean loaded) {
        var column = PortalStructure.Cell.loadedColumn(world, x >> 4, z >> 4);
        return column == null ? !loaded : column.getBlock(x & 15, y, z & 15) == Blocks.bedrock;
    }

    private static boolean eye(WorldServer world, int x, int y, int z, boolean loaded) {
        var column = PortalStructure.Cell.loadedColumn(world, x >> 4, z >> 4);
        if (column == null) return !loaded;
        return column.getBlock(x & 15, y, z & 15) == Blocks.end_portal_frame
            && BlockEndPortalFrame.isEnderEyeInserted(column.getBlockMetadata(x & 15, y, z & 15));
    }
}
