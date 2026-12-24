package dev.immersiveportals.classic.travel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.registry.GameRegistry;
import dev.immersiveportals.classic.ImmersivePortals;
import dev.immersiveportals.classic.api.PortalChangeEvent;
import dev.immersiveportals.classic.api.PortalFace;
import dev.immersiveportals.classic.api.PortalGroup;
import dev.immersiveportals.classic.api.PortalRegistry;
import dev.immersiveportals.classic.api.PortalStructure;
import dev.immersiveportals.classic.config.PortalConfig;
import dev.immersiveportals.classic.core.frame.BlockKind;
import dev.immersiveportals.classic.core.frame.FrameScan;
import dev.immersiveportals.classic.core.frame.FrameScanner;
import dev.immersiveportals.classic.core.frame.PlaneAxis;
import dev.immersiveportals.classic.core.frame.ScanLimits;
import dev.immersiveportals.classic.core.math.Quat;
import dev.immersiveportals.classic.core.math.Vec3D;
import dev.immersiveportals.classic.core.portal.GroupRole;
import dev.immersiveportals.classic.core.portal.PortalFlags;
import dev.immersiveportals.classic.core.portal.PortalSpec;
import dev.immersiveportals.classic.server.PortalStreaming;
import dev.immersiveportals.classic.travel.NetherFrame.Cell;

public class NetherPortals {

    private static final ScanLimits LIMITS = ScanLimits.NETHER_LIKE;
    private static final int VALIDATION_INTERVAL = 20;
    private static final int MAX_SEARCH_TICKS = 400;
    private static final int MAX_PENDING = 64;
    private static final Map<Fire, Request> REQUESTS = new LinkedHashMap<>();
    private static final Map<UUID, BoundFrames> FRAMES = new HashMap<>();
    private static final Set<UUID> DIRTY = new HashSet<>();
    private static PortalLight light;
    private static NetherPlacement search;

    private record BoundFrames(PortalGroup group, List<NetherFrame> frames) {}

    private record Fire(WorldServer world, Cell cell) {

        private boolean present() {
            return cell.loaded(world) && cell.block(world) == Blocks.fire
                && world.getTileEntity(cell.x(), cell.y(), cell.z()) == null;
        }
    }

    private record Request(Fire fire, FrameScan entrance, NetherFrame frame, int started) {

        private int dimension() {
            return frame.dimension();
        }

        private boolean ready() {
            return FrameChanges.writable(fire.world()) && fire.present()
                && frame.intact(true)
                && available(fire.world(), entrance);
        }
    }

    private NetherPortals() {}

    public static void register() {
        light = new PortalLight();
        GameRegistry.registerBlock(light, null, "portal_light");
        MinecraftForge.EVENT_BUS.register(new NetherPortals());
    }

    public static PortalLight light() {
        return light;
    }

    public static void reset() {
        closeSearch();
        REQUESTS.clear();
        FRAMES.clear();
        DIRTY.clear();
    }

    private static void closeSearch() {
        if (search == null) return;
        var current = search;
        search = null;
        current.close();
    }

    public static boolean ignite(World world, int x, int y, int z) {
        if (!PortalConfig.netherPortals || !(world instanceof WorldServer serverWorld)
            || world.isRemote
            || world.restoringBlockSnapshots
            || !PortalStreaming.tickets()
                .isLive(serverWorld)
            || world.provider.dimensionId != 0 && world.provider.dimensionId != -1
            || !DimensionManager.isDimensionRegistered(-1)
            || !serverWorld.func_73046_m()
                .getAllowNether())
            return false;
        var fire = REQUESTS.isEmpty() ? null : new Fire(serverWorld, new Cell(x, y, z));
        if (fire != null && REQUESTS.containsKey(fire)) return fire.present();
        if (REQUESTS.size() >= MAX_PENDING) return false;
        var entrance = scan(serverWorld, x, y, z);
        if (entrance == null) return false;
        if (fire == null) fire = new Fire(serverWorld, new Cell(x, y, z));
        if (!fire.present()) return false;
        var frame = NetherFrame.of(world.provider.dimensionId, entrance);
        REQUESTS.put(
            fire,
            new Request(
                fire,
                entrance,
                frame,
                serverWorld.func_73046_m()
                    .getTickCounter()));
        world.scheduleBlockUpdate(x, y, z, Blocks.fire, Blocks.fire.tickRate(world) + world.rand.nextInt(10));
        return true;
    }

    private static FrameScan scan(WorldServer world, int x, int y, int z) {
        // Most fire is ordinary fire. Reject open planes with straight probes before allocating a flood fill.
        boolean vertical = bounded(world, x, y, z, 0, 1, 0);
        boolean alongX = bounded(world, x, y, z, 1, 0, 0);
        if (!vertical && !alongX) {
            return null;
        }
        if (vertical && alongX) {
            FrameScan scan = scan(world, x, y, z, PlaneAxis.Z);
            if (scan != null) return scan;
        }
        if (!bounded(world, x, y, z, 0, 0, 1)) {
            return null;
        }
        if (vertical) {
            FrameScan scan = scan(world, x, y, z, PlaneAxis.X);
            if (scan != null) return scan;
        }
        return alongX ? scan(world, x, y, z, PlaneAxis.Y) : null;
    }

    private static FrameScan scan(WorldServer world, int x, int y, int z, PlaneAxis axis) {
        return FrameScanner.scan((px, py, pz) -> classify(world, px, py, pz), x, y, z, axis, LIMITS)
            .orElse(null);
    }

    private static boolean bounded(WorldServer world, int x, int y, int z, int dx, int dy, int dz) {
        for (int sign = -1; sign <= 1; sign += 2) {
            boolean found = false;
            for (int step = 1; step <= LIMITS.maxWidth(); step++) {
                int offset = sign * step;
                BlockKind block = classify(world, x + dx * offset, y + dy * offset, z + dz * offset);
                if (block == BlockKind.FRAME) {
                    found = true;
                    break;
                }
                if (block != BlockKind.OPEN) {
                    return false;
                }
            }
            if (!found) return false;
        }
        return true;
    }

    private static BlockKind classify(WorldServer world, int x, int y, int z) {
        if (y < 0 || y >= 256) return BlockKind.UNKNOWN;
        var column = PortalStructure.Cell.loadedColumn(world, x >> 4, z >> 4);
        if (column == null) return BlockKind.UNKNOWN;
        Block block = column.getBlock(x & 15, y, z & 15);
        if (block == Blocks.obsidian) return BlockKind.FRAME;
        if (block == Blocks.air || block == Blocks.fire) return BlockKind.OPEN;
        return block == light && column.getBlockMetadata(x & 15, y, z & 15) == PortalLight.NETHER ? BlockKind.OPEN
            : BlockKind.SOLID;
    }

    public static void tick(MinecraftServer server, PortalRegistry registry, int tick) {
        validate(registry, tick);
        if (REQUESTS.isEmpty()) return;
        var request = REQUESTS.values()
            .iterator()
            .next();
        boolean finished = true;
        try {
            finished = tick - request.started() >= MAX_SEARCH_TICKS || step(server, registry, request);
        } catch (RuntimeException | LinkageError ex) {
            ImmersivePortals.LOG.error(
                "Failed to pair an obsidian frame at {}",
                request.entrance()
                    .center(),
                ex);
        } finally {
            if (finished && REQUESTS.remove(request.fire(), request)) closeSearch();
        }
    }

    private static boolean step(MinecraftServer server, PortalRegistry registry, Request request) {
        var source = request.fire()
            .world();
        int targetId = request.dimension() == 0 ? -1 : 0;
        if (!PortalStreaming.tickets()
            .isLive(source) || source.provider.dimensionId != request.dimension()
            || !PortalConfig.netherPortals
            || !server.getAllowNether()
            || !DimensionManager.isDimensionRegistered(targetId)
            || search != null && !search.active()) return true;
        if (!FrameChanges.writable(source) || !request.frame()
            .loaded(source)) {
            closeSearch();
            REQUESTS.remove(request.fire());
            REQUESTS.put(request.fire(), request);
            return false;
        }
        if (!request.fire()
            .present()
            || !request.frame()
                .intact(false))
            return true;
        var cell = request.fire()
            .cell();
        if (occupied(source, cell.x(), cell.y(), cell.z())) {
            markDirty(source, cell.x(), cell.y(), cell.z());
            return true;
        }
        if (search == null && !request.ready()) return true;
        var target = PortalStreaming.tickets()
            .prepareWorld(targetId);
        if (target == null) return false;
        if (!FrameChanges.writable(target) || target.provider.dimensionId != targetId) return true;
        if (search == null) search = new NetherPlacement(source, target, request.entrance());
        if (!search.step()) return false;
        var plan = search.plan();
        if (plan == null) {
            Vec3D center = request.entrance()
                .center();
            EntityPlayer player = source.getClosestPlayer(center.x(), center.y(), center.z(), 24);
            if (player != null) player.addChatMessage(new ChatComponentTranslation("ipclassic.portal.no_safe_exit"));
            return true;
        }
        link(registry, source, target, request, plan);
        return true;
    }

    private static void link(PortalRegistry registry, WorldServer source, WorldServer target, Request request,
        NetherPlacement.Plan plan) {
        FrameScan entrance = request.entrance();
        int targetId = target.provider.dimensionId;
        PortalSpec spec = new PortalSpec(
            UUID.randomUUID(),
            GroupRole.PRIMARY,
            entrance.center(),
            entrance.surfaceFrame()
                .orientation(),
            entrance.surfaceShape(),
            Integer.toString(targetId),
            plan.exit()
                .center(),
            Quat.IDENTITY,
            1,
            PortalFlags.DEFAULTS | PortalFlags.FRAME_BOUND,
            null);
        PortalGroup group = new PortalGroup(request.dimension(), spec, true, true);
        NetherFrame exit = NetherFrame.of(targetId, plan.exit());
        if (!request.ready() || !available(target, plan.exit())
            || MinecraftForge.EVENT_BUS.post(new PortalFrameEvent(source, target, group, plan.additions()))
            || !PortalConfig.netherPortals
            || !source.func_73046_m()
                .getAllowNether()
            || !request.ready()
            || search == null
            || !plan.equals(search.plan())) return;
        try (var changes = new FrameChanges()) {
            if (!changes.placeObsidian(target, plan.additions()) || search == null
                || !search.assembled()
                || !PortalConfig.netherPortals
                || !source.func_73046_m()
                    .getAllowNether()
                || !request.ready()
                || !exit.intact(true)
                || !changes.intact()) return;
            registry.create(group);
            if (registry.find(group.id()) != group) return;
            changes.commit();
            ImmersivePortals.LOG.info(
                "Linked {}x{} obsidian portal {} in {} to {} in {}",
                entrance.width(),
                entrance.height(),
                entrance.center(),
                request.dimension(),
                plan.exit()
                    .center(),
                targetId);
        }
    }

    private static boolean available(WorldServer world, FrameScan scan) {
        var min = Cell.at(scan.axis(), scan.minA(), scan.minB(), scan.plane());
        var max = Cell.at(scan.axis(), scan.minA() + scan.width() - 1, scan.minB() + scan.height() - 1, scan.plane());
        return FrameChanges.available(world, min, max);
    }

    public static boolean occupied(World world, int x, int y, int z) {
        return gateAt(world, x, y, z) != null;
    }

    public static boolean ownsLight(WorldServer world, Cell cell, int metadata) {
        var group = gateAt(world, cell.x(), cell.y(), cell.z());
        return group != null && metadata == (group.primary()
            .hasFlag(PortalFlags.END_FRAME) ? PortalLight.END : PortalLight.NETHER);
    }

    public static void markDirty(World world, int x, int y, int z) {
        var group = gateAt(world, x, y, z);
        if (group != null) DIRTY.add(group.id());
    }

    private static PortalGroup gateAt(World world, int x, int y, int z) {
        if (!(world instanceof WorldServer server) || !PortalStreaming.tickets()
            .isLive(server)) return null;
        var center = new Vec3D(x + 0.5, y + 0.5, z + 0.5);
        for (PortalFace face : PortalRegistry.get(server)
            .nearby(server.provider.dimensionId, center, 0.5)) {
            var portal = face.portal();
            if (!portal.hasFlag(PortalFlags.FRAME_BOUND)) continue;
            var marker = portal.hasFlag(PortalFlags.END_FRAME) ? center.add(0, EndPortals.HEIGHT - 0.5, 0) : center;
            if (Math.abs(portal.signedDistance(marker)) <= 1e-6 && portal.projectsInside(marker)) return face.group();
        }
        return null;
    }

    private static List<NetherFrame> frames(PortalGroup group, PortalRegistry registry) {
        var stored = FRAMES.get(group.id());
        if (stored != null && stored.group() == group) return stored.frames();
        List<NetherFrame> frames = new ArrayList<>(2);
        /*
         * A removed group's light must be cleared with its former geometry, even if its UUID was reused.
         */
        var faces = registry == null ? List.<PortalFace>of() : registry.faces(group);
        if (faces.isEmpty()) faces = group.faces();
        for (PortalFace face : faces) {
            if (face.role() == GroupRole.PRIMARY || face.role() == GroupRole.REVERSE)
                frames.add(NetherFrame.of(face.portal()));
        }
        FRAMES.put(group.id(), new BoundFrames(group, frames));
        return frames;
    }

    public static boolean intact(PortalGroup group) {
        return intact(group, 0, null);
    }

    public static boolean intact(PortalGroup group, int dimension, Cell landing) {
        return !group.primary()
            .hasFlag(PortalFlags.FRAME_BOUND) || intact(group, frames(group, null), dimension, landing);
    }

    private static boolean intact(PortalGroup group, List<NetherFrame> frames, int dimension, Cell landing) {
        boolean end = group.primary()
            .hasFlag(PortalFlags.END_FRAME);
        for (NetherFrame frame : frames) {
            if (end) {
                if (!EndPortals.intact(group, frame)) return false;
            } else if (!frame.intact(false, frame.dimension() == dimension ? landing : null)) return false;
        }
        return true;
    }

    private static void validate(PortalRegistry registry, int tick) {
        List<PortalGroup> due = null;
        for (PortalGroup group : registry.groups()) {
            if (!group.primary()
                .hasFlag(PortalFlags.FRAME_BOUND)) continue;
            if (!DIRTY.remove(group.id()) && Math.floorMod(
                group.id()
                    .hashCode() + tick,
                VALIDATION_INTERVAL) != 0) continue;
            if (due == null) due = new ArrayList<>();
            due.add(group);
        }
        if (due == null) return;
        for (var group : due) {
            if (registry.find(group.id()) != group) continue;
            var frames = frames(group, registry);
            if (!intact(group, frames, 0, null)) {
                if (registry.find(group.id()) == group) registry.remove(group.id());
            } else if (registry.find(group.id()) == group && !group.primary()
                .hasFlag(PortalFlags.END_FRAME)) {
                    for (NetherFrame frame : frames) frame.setLight(true);
                }
        }
    }

    @SubscribeEvent
    public void onChange(PortalChangeEvent event) {
        if (event.previous != null && event.previous.primary()
            .hasFlag(PortalFlags.FRAME_BOUND)) {
            var previous = frames(event.previous, null);
            FRAMES.remove(event.previous.id());
            DIRTY.remove(event.previous.id());
            for (NetherFrame frame : previous) {
                if (event.previous.primary()
                    .hasFlag(PortalFlags.END_FRAME)) EndPortals.clear(frame);
                else frame.setLight(false);
            }
        }
        if (event.current != null && event.current.primary()
            .hasFlag(PortalFlags.FRAME_BOUND) && event.registry.find(event.current.id()) == event.current) {
            DIRTY.add(event.current.id());
            if (!event.current.primary()
                .hasFlag(PortalFlags.END_FRAME)) {
                for (NetherFrame frame : frames(event.current, event.registry)) frame.setLight(true);
            }
        }
    }
}
